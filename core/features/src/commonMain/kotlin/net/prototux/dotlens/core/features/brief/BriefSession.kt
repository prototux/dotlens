package net.prototux.dotlens.core.features.brief

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.prototux.dotlens.core.device.ForwardedInput
import net.prototux.dotlens.core.device.GestureKind
import net.prototux.dotlens.core.device.GlassesEvent
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.TextPort
import net.prototux.dotlens.core.device.audio.AudioException
import net.prototux.dotlens.core.device.audio.AudioIn
import net.prototux.dotlens.core.device.audio.FallbackAudioIn
import net.prototux.dotlens.core.device.audio.MicPort
import net.prototux.dotlens.core.features.FeatureContext
import net.prototux.dotlens.core.features.transcribe.CaptionConfig
import net.prototux.dotlens.core.features.transcribe.LiveCaptions
import net.prototux.dotlens.core.providers.ProviderResult
import net.prototux.dotlens.core.providers.stt.SttOptions

/** One talk: listens, keeps the brief up to date, draws it, and answers taps, until [end]. */
internal class BriefSession(
    private val port: TextPort,
    private val ctx: FeatureContext,
    private val deps: BriefDeps,
    private val settings: BriefSettings,
    private val state: MutableStateFlow<BriefState>,
) {
    /** Compared by identity: asking twice for the same thing asks again. */
    private class Ask(val what: BriefAsk)

    private val lines = MutableStateFlow<List<String>>(emptyList())
    private val asked = MutableStateFlow<Ask?>(null)
    private val ended = CompletableDeferred<Unit>()

    /** False once the glasses closed the page themselves. */
    private var pageUp = false

    fun end() {
        ended.complete(Unit)
    }

    fun ask(what: BriefAsk) {
        asked.value = Ask(what)
    }

    fun transcript(): String = lines.value.joinToString("\n")

    suspend fun run() {
        val writer = deps.llm()?.let(::BriefWriter)
        if (writer == null) return problem("no language model is configured")
        // The page first: on the G2 the glasses' microphone works only while one of our pages is up.
        val opened = port.show(BriefPage.LISTENING)
        if (opened != PortResult.Ok) return problem("the glasses did not show the page ($opened)")
        pageUp = true
        coroutineScope {
            val work = launch {
                launch { draw() }
                launch { listen() }
                launch { keepUp(writer) }
                launch { asked.collectLatest { a -> if (a != null) help(writer, a) else state.update { it.copy(help = null) } } }
                launch { ctx.events.collect(::on) }
            }
            ended.await()
            work.cancel()
        }
    }

    suspend fun close() {
        if (!pageUp) return
        pageUp = false
        val r = port.clear()
        if (r != PortResult.Ok && r != PortResult.NotConnected) ctx.log("brief: page not closed: $r")
    }

    private suspend fun draw() {
        // A StateFlow keeps the newest only, so a slow link skips pages instead of queueing them.
        state.map { it.help ?: BriefPage.of(it.brief) }.distinctUntilChanged().collect { page ->
            val r = port.show(page)
            if (r != PortResult.Ok) ctx.log("brief: page not shown: $r")
        }
    }

    private suspend fun listen() {
        val stt = deps.stt() ?: return problem("no speech-to-text provider is configured")
        val mic = microphone() ?: return problem("no microphone")
        val language = settings.language.takeUnless { it == BriefSettings.AUTO } ?: ""
        val config = CaptionConfig(interim = null, options = SttOptions(language = language))
        try {
            LiveCaptions(stt, config, ctx.log).captions(mic.capture()).collect { c ->
                lines.update { it + c.text }
                state.update { it.copy(heard = it.heard + 1) }
            }
        } catch (e: AudioException) {
            problem("the microphone failed")
            ctx.log("brief: microphone failed: ${e.message}")
        }
    }

    private fun microphone(): AudioIn? {
        val glasses = ctx.port(MicPort)?.hub
        val phone = deps.phoneMic
        if (glasses == null || phone == null) return glasses ?: phone
        return FallbackAudioIn(glasses, phone) { ctx.log("brief: $it; using the ${phone.name} microphone") }
    }

    /** One call per interval at most, and none while nobody speaks. A failed call is retried with what came since. */
    private suspend fun keepUp(writer: BriefWriter) {
        var done = 0
        while (true) {
            lines.first { it.size > done }
            delay(settings.interval)
            val all = lines.value
            when (val r = writer.update(state.value.brief, all.drop(done).joinToString("\n"))) {
                is ProviderResult.Ok -> {
                    done = all.size
                    state.update { it.copy(brief = r.value, problem = null) }
                }
                is ProviderResult.Failed -> {
                    ctx.log("brief: update failed: ${r.error.message}")
                    problem("the language model did not update the brief")
                }
            }
        }
    }

    private suspend fun help(writer: BriefWriter, a: Ask) {
        state.update { it.copy(help = if (a.what == BriefAsk.Answer) "Finding an answer\u2026" else "Recapping\u2026") }
        val text = if (lines.value.isEmpty()) "Nothing heard yet." else {
            when (val r = writer.help(a.what, state.value.brief, transcript())) {
                is ProviderResult.Ok -> r.value.ifEmpty { "No suggestion." }
                is ProviderResult.Failed -> "The language model did not answer.".also { ctx.log("brief: help failed: ${r.error.message}") }
            }
        }
        state.update { it.copy(help = text) }
        delay(HELP_TIME)
        asked.compareAndSet(a, null)
    }

    /** Tap or forward: an answer. Back: a recap. While help is up any of them returns to the brief. */
    private fun on(e: GlassesEvent) {
        when (e) {
            ForwardedInput.Click, ForwardedInput.ScrollBottom -> tapped(BriefAsk.Answer)
            ForwardedInput.ScrollTop -> tapped(BriefAsk.Recap)
            is ForwardedInput.TextEvent -> when (e.gesture) {
                GestureKind.Click, GestureKind.ScrollBottom -> tapped(BriefAsk.Answer)
                GestureKind.ScrollTop -> tapped(BriefAsk.Recap)
                GestureKind.DoubleClick -> end()
            }
            ForwardedInput.DoubleClick -> end()
            ForwardedInput.SystemExit -> {
                pageUp = false
                end()
            }
            else -> {}
        }
    }

    private fun tapped(what: BriefAsk) {
        if (asked.value != null) asked.value = null else ask(what)
    }

    private fun problem(text: String) = state.update { it.copy(problem = text) }

    private companion object {
        /** Long enough to read 40 words twice. */
        val HELP_TIME: Duration = 25.seconds
    }
}
