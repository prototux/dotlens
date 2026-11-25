package net.prototux.nothingeven.core.features.translate

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.prototux.nothingeven.core.device.LanguagePair
import net.prototux.nothingeven.core.device.PortKey
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.TranslatePort
import net.prototux.nothingeven.core.device.TranslateRequest
import net.prototux.nothingeven.core.device.audio.AudioException
import net.prototux.nothingeven.core.device.audio.AudioIn
import net.prototux.nothingeven.core.features.Feature
import net.prototux.nothingeven.core.features.FeatureContext
import net.prototux.nothingeven.core.features.transcribe.CaptionConfig
import net.prototux.nothingeven.core.features.transcribe.LiveCaptions
import net.prototux.nothingeven.core.features.transcribe.speechInput
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.settings.SettingsSchema
import net.prototux.nothingeven.core.providers.stt.SttOptions
import net.prototux.nothingeven.core.providers.stt.SttProvider
import net.prototux.nothingeven.core.providers.translate.TranslateProvider
import kotlin.concurrent.Volatile

/** Everything Translate uses besides the glasses; the app graph builds it from config.toml and the SecretStore. */
class TranslateDeps(
    /** The phone's or desktop's microphone, used when the glasses send no audio. */
    val audioIn: AudioIn? = null,
    /** The configured speech-to-text provider, read at each session start (null: not configured). */
    val stt: suspend () -> SttProvider? = { null },
    /** The translator the setting names, read at each session start (null: not configured). */
    val translator: suspend (TranslateBackend) -> TranslateProvider? = { null },
)

/** A heard line and its translation, for the phone. */
data class TranslatedLine(val source: String, val translation: String)

/**
 * Translate (PLAN §4b, D32): the glasses' native Translate app fed by the phone. The wearer opens it (or the phone
 * calls [start]); the session opens with the language pair and the picker list, listens on the glasses'
 * microphone (else the phone's), shows each growing line as it is heard and each finished line with its
 * translation by the chosen provider. A language picked on the glasses becomes the source language until the
 * configured pair changes (v1 `pick_language`).
 */
class TranslateFeature(private val deps: TranslateDeps = TranslateDeps()) : Feature {
    override val id = ID
    override val requires: Set<PortKey<*>> = setOf(TranslatePort)
    override val settings: SettingsSchema = TranslateConfigs.schema

    private val commands = Channel<Command>(Channel.UNLIMITED)
    private val linesState = MutableStateFlow<List<TranslatedLine>>(emptyList())
    private val pairState = MutableStateFlow<LanguagePair?>(null)

    /** The last [KEEP_LINES] finished lines, oldest first. */
    val lines: StateFlow<List<TranslatedLine>> = linesState.asStateFlow()

    /** The pair of the running session; null while none runs. */
    val pair: StateFlow<LanguagePair?> = pairState.asStateFlow()

    @Volatile
    private var running = false

    /** Opens Translate on the glasses from the phone; false while the feature is not running on glasses. */
    fun start(): Boolean = running && commands.trySend(Command.Start).isSuccess

    fun stop(): Boolean = running && commands.trySend(Command.Stop).isSuccess

    override suspend fun run(ctx: FeatureContext): Unit = coroutineScope {
        val port = ctx.port(TranslatePort) ?: return@coroutineScope
        val settings = ctx.settings.map(TranslateConfigs::parse).stateIn(this)
        val session = Session(ctx, port, settings, this)
        running = true
        try {
            // One stream, so the session's state is only touched from here.
            merge(port.requests.map { Command.Glasses(it) }, commands.receiveAsFlow(), settings.map { Command.Configured(it) })
                .collect { session.on(it) }
        } finally {
            running = false
            pairState.value = null
        }
    }

    private sealed interface Command {
        data object Start : Command
        data object Stop : Command
        data class Glasses(val request: TranslateRequest) : Command
        data class Configured(val settings: TranslateSettings) : Command
    }

    private inner class Session(
        private val ctx: FeatureContext,
        private val port: TranslatePort,
        private val settings: StateFlow<TranslateSettings>,
        private val scope: CoroutineScope,
    ) {
        private var open = false
        private var listening: Job? = null

        /** Languages picked on the glasses; dropped when the configured pair changes. */
        private var pickedSource: String? = null
        private var pickedTarget: String? = null
        private var configuredPair: LanguagePair? = null

        suspend fun on(c: Command) {
            when (c) {
                is Command.Configured -> {
                    if (configuredPair != null && configuredPair != c.settings.pair) {
                        pickedSource = null
                        pickedTarget = null
                    }
                    configuredPair = c.settings.pair
                }
                Command.Start -> begin()
                Command.Stop -> end(closeGlasses = true)
                is Command.Glasses -> when (val r = c.request) {
                    TranslateRequest.Opened -> begin()
                    TranslateRequest.Resumed -> if (open) listen() else begin()
                    TranslateRequest.Paused -> listening?.cancel()
                    TranslateRequest.Closed -> end(closeGlasses = false)
                    is TranslateRequest.LanguagePicked -> pick(r.key)
                }
            }
        }

        private fun current(): TranslateSettings {
            val s = settings.value
            return s.copy(source = pickedSource ?: s.source, target = pickedTarget ?: s.target)
        }

        private suspend fun begin() {
            if (open) return
            val s = current()
            val r = port.open(s.pair, s.picker)
            if (r != PortResult.Ok) return ctx.log("translate: the glasses did not open Translate: $r")
            open = true
            pairState.value = s.pair
            listen()
        }

        private suspend fun end(closeGlasses: Boolean) {
            listening?.cancel()
            listening = null
            if (closeGlasses && open) port.close().takeIf { it != PortResult.Ok }?.let { ctx.log("translate: close: $it") }
            open = false
            pairState.value = null
        }

        /** v1: `FR` sets the source and keeps our target; `FR>EN` sets both. */
        private fun pick(key: String) {
            val src = key.substringBefore('>').trim()
            val dst = key.substringAfter('>', "").trim()
            if (src.isNotEmpty()) pickedSource = TranslateSettings.code(src)
            if (dst.isNotEmpty()) pickedTarget = TranslateSettings.code(dst)
            ctx.log("translate: $key picked on the glasses")
            if (open) {
                pairState.value = current().pair
                listening?.cancel()
                listen()
            }
        }

        private fun listen() {
            if (listening?.isActive == true) return
            listening = scope.launch { captions(current()) }
        }

        private suspend fun captions(s: TranslateSettings) {
            val stt = deps.stt() ?: return ctx.log("translate: no speech-to-text provider is configured")
            val translator = deps.translator(s.backend) ?: return ctx.log("translate: no ${s.backend} translator is configured")
            val mic = speechInput(ctx, deps.audioIn, "translate") ?: return ctx.log("translate: no microphone")
            val language = s.source.takeUnless { it == TranslateSettings.AUTO } ?: ""
            try {
                LiveCaptions(stt, CaptionConfig(options = SttOptions(language = language)), ctx.log).captions(mic.capture()).collect { c ->
                    if (c.final) shown(c.text, translate(translator, c.text, s), s) else show(c.text, PARTIAL, final = false)
                }
            } catch (e: AudioException) {
                ctx.log("translate: microphone failed: ${e.message}")
            }
        }

        private suspend fun translate(t: TranslateProvider, text: String, s: TranslateSettings): String =
            when (val r = t.translate(text, source = s.source, target = s.target)) {
                is ProviderResult.Ok -> r.value.trim()
                is ProviderResult.Failed -> "".also { ctx.log("translate: translation failed: ${r.error.message}") }
            }

        private suspend fun shown(source: String, translation: String, s: TranslateSettings) {
            show(if (s.showOriginal) source else "", translation, final = true)
            linesState.update { (it + TranslatedLine(source, translation)).takeLast(KEEP_LINES) }
        }

        private suspend fun show(source: String, translation: String, final: Boolean) {
            val r = port.result(source, translation, final)
            if (r != PortResult.Ok) ctx.log("translate: line not shown: $r")
        }
    }

    companion object {
        val ID = FeatureId("translate")

        /** v1 shows a growing line with an ellipsis where its translation will be. */
        const val PARTIAL = "…"
        const val KEEP_LINES = 50
    }
}
