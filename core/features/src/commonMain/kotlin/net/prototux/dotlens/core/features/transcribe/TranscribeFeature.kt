package net.prototux.dotlens.core.features.transcribe

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.prototux.dotlens.core.device.PortKey
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.TranscribePort
import net.prototux.dotlens.core.device.TranscribeRequest
import net.prototux.dotlens.core.device.audio.AudioException
import net.prototux.dotlens.core.device.audio.AudioIn
import net.prototux.dotlens.core.features.Feature
import net.prototux.dotlens.core.features.FeatureContext
import net.prototux.dotlens.core.features.evenai.LocalTime
import net.prototux.dotlens.core.features.notes.NoteSink
import net.prototux.dotlens.core.net.FeatureId
import net.prototux.dotlens.core.providers.notes.NoteWrite
import net.prototux.dotlens.core.providers.settings.SettingField
import net.prototux.dotlens.core.providers.settings.SettingType
import net.prototux.dotlens.core.providers.settings.SettingValue
import net.prototux.dotlens.core.providers.settings.SettingValues
import net.prototux.dotlens.core.providers.settings.SettingsSchema
import net.prototux.dotlens.core.providers.stt.SttOptions
import net.prototux.dotlens.core.providers.stt.SttProvider
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Instant

/** Everything Transcribe uses besides the glasses; the app graph builds it. */
class TranscribeDeps(
    /** The phone's or desktop's microphone, used when the glasses send no audio. */
    val audioIn: AudioIn? = null,
    /** The configured speech-to-text provider, read at each session start (null: not configured). */
    val stt: suspend () -> SttProvider? = { null },
    /** Where finished transcripts are saved with `save_to_notes` (the notes feature). */
    val notes: NoteSink? = null,
    val utcOffset: (Instant) -> Duration = { Duration.ZERO },
)

/** `[features.transcribe]`, validated. [language] is an ISO 639-1 code or `auto`. */
data class TranscribeSettings(val language: String = AUTO, val saveToNotes: Boolean = false) {
    companion object {
        const val AUTO = "auto"
    }
}

/** What the phone shows of the running session. */
data class TranscribeSession(val lines: List<String>, val partial: String?, val onGlasses: Boolean)

/**
 * Transcribe (PLAN §4b): live captions of what is said around the wearer, from the glasses' microphone (else
 * the phone's) through the user's STT provider, on the glasses' Transcribe app; the finished transcript can be
 * saved as a note. Starts when the wearer opens the app or from the phone ([start]). The G2 service may not
 * exist in the firmware (evenapp v1 found no handler): when the glasses refuse, the session runs on the phone.
 */
class TranscribeFeature(private val deps: TranscribeDeps = TranscribeDeps()) : Feature {
    override val id = ID
    override val requires: Set<PortKey<*>> = setOf(TranscribePort)
    override val settings: SettingsSchema = SCHEMA

    private val commands = Channel<Command>(Channel.UNLIMITED)
    private val sessionState = MutableStateFlow<TranscribeSession?>(null)

    /** The running session; null while none runs. */
    val session: StateFlow<TranscribeSession?> = sessionState.asStateFlow()

    @Volatile
    private var running = false

    /** Starts a session from the phone; false while the feature is not running on glasses. */
    fun start(): Boolean = running && commands.trySend(Command.Start).isSuccess

    fun stop(): Boolean = running && commands.trySend(Command.Stop).isSuccess

    override suspend fun run(ctx: FeatureContext): Unit = coroutineScope {
        val port = ctx.port(TranscribePort) ?: return@coroutineScope
        val settings = ctx.settings.map(::parse).stateIn(this)
        val s = Session(ctx, port, settings)
        running = true
        try {
            merge(port.requests.map { Command.Glasses(it) }, commands.receiveAsFlow()).collect { s.on(it, this) }
        } finally {
            running = false
            // A dropped link must not lose the transcript.
            withContext(NonCancellable) { s.finish(closeGlasses = false) }
        }
    }

    private sealed interface Command {
        data object Start : Command
        data object Stop : Command
        data class Glasses(val request: TranscribeRequest) : Command
    }

    private inner class Session(private val ctx: FeatureContext, private val port: TranscribePort, private val settings: StateFlow<TranscribeSettings>) {
        private var listening: Job? = null
        private var glassesOpen = false
        private var startedAt: Instant? = null
        private val lines = mutableListOf<String>()

        suspend fun on(c: Command, scope: CoroutineScope) {
            when (c) {
                Command.Start -> begin(scope)
                Command.Stop -> finish(closeGlasses = true)
                is Command.Glasses -> when (c.request) {
                    TranscribeRequest.Opened -> begin(scope)
                    TranscribeRequest.Resumed -> if (startedAt == null) begin(scope) else listen(scope)
                    TranscribeRequest.Paused -> listening?.cancel()
                    TranscribeRequest.Closed -> {
                        glassesOpen = false
                        finish(closeGlasses = false)
                    }
                }
            }
        }

        private suspend fun begin(scope: CoroutineScope) {
            if (startedAt != null) return
            val r = port.open()
            glassesOpen = r == PortResult.Ok
            if (!glassesOpen) ctx.log("transcribe: the glasses did not open Transcribe ($r); captions stay on the phone")
            startedAt = ctx.clock.now()
            lines.clear()
            publish(null)
            listen(scope)
        }

        private fun listen(scope: CoroutineScope) {
            if (listening?.isActive == true) return
            listening = scope.launch { captions() }
        }

        private suspend fun captions() {
            val stt = deps.stt() ?: return ctx.log("transcribe: no speech-to-text provider is configured")
            val mic = speechInput(ctx, deps.audioIn, "transcribe") ?: return ctx.log("transcribe: no microphone")
            val language = settings.value.language.takeUnless { it == TranscribeSettings.AUTO } ?: ""
            try {
                LiveCaptions(stt, CaptionConfig(options = SttOptions(language = language)), ctx.log).captions(mic.capture()).collect { c ->
                    if (c.final) lines += c.text
                    publish(if (c.final) null else c.text)
                    if (glassesOpen) {
                        val r = port.caption(c.text, c.final)
                        if (r != PortResult.Ok) ctx.log("transcribe: caption not shown: $r")
                    }
                }
            } catch (e: AudioException) {
                ctx.log("transcribe: microphone failed: ${e.message}")
            }
        }

        /** Ends the session: the glasses' app closed (unless they closed it) and the transcript saved when asked. */
        suspend fun finish(closeGlasses: Boolean) {
            val began = startedAt ?: return
            startedAt = null
            // Joined, so the last line is in and nobody writes [lines] any more.
            listening?.cancelAndJoin()
            listening = null
            // From here on the session is over for a second finish, so a link lost now must not cancel the save.
            withContext(NonCancellable) { closeAndSave(began, closeGlasses) }
        }

        private suspend fun closeAndSave(began: Instant, closeGlasses: Boolean) {
            if (closeGlasses && glassesOpen) port.close().takeIf { it != PortResult.Ok }?.let { ctx.log("transcribe: close: $it") }
            glassesOpen = false
            sessionState.value = null
            val text = lines.joinToString("\n")
            if (text.isBlank() || !settings.value.saveToNotes) return
            val sink = deps.notes ?: return ctx.log("transcribe: no notes back-end to save the transcript to")
            val title = "Transcript ${LocalTime(deps.utcOffset).stamp(began)}"
            try {
                when (val w = sink.save(title, text)) {
                    is NoteWrite.Saved -> ctx.log("transcribe: saved as a note")
                    is NoteWrite.Conflict -> ctx.log("transcribe: the notes back-end refused the transcript (conflict)")
                    is NoteWrite.Failed -> ctx.log("transcribe: saving the transcript failed: ${w.error.message}")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ctx.log("transcribe: saving the transcript failed: ${e.message}")
            }
        }

        private fun publish(partial: String?) {
            sessionState.value = TranscribeSession(lines.toList(), partial, glassesOpen)
        }
    }

    companion object {
        val ID = FeatureId("transcribe")
        const val LANGUAGE = "language"
        const val SAVE_TO_NOTES = "save_to_notes"

        val SCHEMA = SettingsSchema(
            listOf(
                Feature.enabledField(default = true),
                SettingField(LANGUAGE, SettingType.Text, "Language", default = SettingValue.Text(TranscribeSettings.AUTO)),
                SettingField(SAVE_TO_NOTES, SettingType.Flag, "Save to Notes", default = SettingValue.Flag(false)),
            ),
        )

        fun parse(v: SettingValues) = TranscribeSettings(
            language = v.text(LANGUAGE).trim().lowercase().ifEmpty { TranscribeSettings.AUTO },
            saveToNotes = v.flag(SAVE_TO_NOTES),
        )
    }
}
