package net.prototux.dotlens.core.features.brief

import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import net.prototux.dotlens.core.device.PortKey
import net.prototux.dotlens.core.device.TextPort
import net.prototux.dotlens.core.device.audio.AudioIn
import net.prototux.dotlens.core.features.Feature
import net.prototux.dotlens.core.features.FeatureContext
import net.prototux.dotlens.core.features.FeatureId
import net.prototux.dotlens.core.features.evenai.LocalTime
import net.prototux.dotlens.core.features.notes.NoteSink
import net.prototux.dotlens.core.features.notes.NoteWrite
import net.prototux.dotlens.core.providers.llm.LlmProvider
import net.prototux.dotlens.core.providers.settings.SettingField
import net.prototux.dotlens.core.providers.settings.SettingType
import net.prototux.dotlens.core.providers.settings.SettingValue
import net.prototux.dotlens.core.providers.settings.SettingValues
import net.prototux.dotlens.core.providers.settings.SettingsSchema
import net.prototux.dotlens.core.providers.stt.SttProvider

/** Everything the live brief uses besides the glasses; the app graph builds it. */
class BriefDeps(
    /** The phone's or desktop's microphone, used when the glasses send no audio. */
    val phoneMic: AudioIn? = null,
    val stt: suspend () -> SttProvider? = { null },
    val llm: suspend () -> LlmProvider? = { null },
    /** Where a finished talk is saved with `save_to_notes`. */
    val notes: NoteSink? = null,
    val utcOffset: (Instant) -> Duration = { Duration.ZERO },
)

/** `[brief]`, validated. [language] is an ISO 639-1 code or `auto`. */
data class BriefSettings(val language: String = AUTO, val interval: Duration = 20.seconds, val saveToNotes: Boolean = false) {
    companion object {
        const val AUTO = "auto"
    }
}

/** What the phone shows. After a session its last brief stays until the next one starts. */
data class BriefState(
    val running: Boolean = false,
    val brief: Brief = Brief(),
    /** The answer or recap on the glasses now. */
    val help: String? = null,
    /** Finished utterances heard so far. */
    val heard: Int = 0,
    val problem: String? = null,
)

/**
 * Live brief: an experiment beside Conversate, which copies Even's. One model keeps a short brief of the talk (topic,
 * open questions, promises, names and numbers) on a steady page that this app draws; nothing pops up. A tap asks for
 * help: a suggested answer, or a recap of what was missed. It needs only [TextPort], so it runs on the G1 too.
 * Off unless the user turns it on; started and stopped from the phone, or ended with a double tap.
 */
class BriefFeature(private val deps: BriefDeps = BriefDeps()) : Feature {
    override val id = ID
    override val requires: Set<PortKey<*>> = setOf(TextPort)
    override val settings: SettingsSchema = SCHEMA

    private val stateFlow = MutableStateFlow(BriefState())
    val state: StateFlow<BriefState> = stateFlow.asStateFlow()

    private val starts = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    private var running = false

    @Volatile
    private var session: BriefSession? = null

    /** False while the feature is off or no glasses are connected. */
    fun start(): Boolean = running && starts.trySend(Unit).isSuccess

    fun stop(): Boolean = session?.let { it.end(); true } ?: false

    /** Asks from the phone, as a tap on the glasses does. */
    fun ask(what: BriefAsk): Boolean = session?.let { it.ask(what); true } ?: false

    override suspend fun run(ctx: FeatureContext): Unit = coroutineScope {
        val port = ctx.port(TextPort) ?: return@coroutineScope
        // A start pressed for an earlier connection is stale.
        starts.tryReceive()
        running = true
        try {
            for (start in starts) talk(port, ctx)
        } finally {
            running = false
        }
    }

    private suspend fun talk(port: TextPort, ctx: FeatureContext) {
        val settings = parse(ctx.settings.value)
        val began = ctx.clock.now()
        stateFlow.value = BriefState(running = true)
        val s = BriefSession(port, ctx, deps, settings, stateFlow)
        session = s
        try {
            s.run()
        } catch (e: CancellationException) {
            stateFlow.update { it.copy(problem = "the glasses disconnected during the talk") }
            throw e
        } finally {
            session = null
            // A lost link must not lose what was heard.
            withContext(NonCancellable) {
                s.close()
                stateFlow.update { it.copy(running = false, help = null) }
                if (settings.saveToNotes) save(began, s.transcript(), ctx)
            }
        }
    }

    private suspend fun save(began: Instant, text: String, ctx: FeatureContext) {
        if (text.isBlank()) return
        val sink = deps.notes ?: return ctx.log("brief: no notes back-end to save the talk to")
        try {
            val w = sink.save("Talk ${LocalTime(deps.utcOffset).stamp(began)}", text)
            if (w !is NoteWrite.Saved) stateFlow.update { it.copy(problem = "the talk could not be saved to Notes") }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ctx.log("brief: saving the talk failed: ${e::class.simpleName}")
            stateFlow.update { it.copy(problem = "the talk could not be saved to Notes") }
        }
    }

    companion object {
        val ID = FeatureId("brief")
        const val LANGUAGE = "language"
        const val INTERVAL = "update_interval_s"
        const val SAVE_TO_NOTES = "save_to_notes"
        const val MIN_INTERVAL = 5L
        const val MAX_INTERVAL = 300L

        val SCHEMA = SettingsSchema(
            listOf(
                Feature.enabledField(default = false),
                SettingField(LANGUAGE, SettingType.Text, "Language", default = SettingValue.Text(BriefSettings.AUTO)),
                SettingField(
                    INTERVAL, SettingType.Integer, "Seconds between updates",
                    default = SettingValue.Integer(BriefSettings().interval.inWholeSeconds),
                    range = MIN_INTERVAL.toDouble()..MAX_INTERVAL.toDouble(),
                ),
                SettingField(SAVE_TO_NOTES, SettingType.Flag, "Save to Notes", default = SettingValue.Flag(false)),
            ),
        )

        fun parse(v: SettingValues) = BriefSettings(
            language = v.text(LANGUAGE).trim().lowercase().ifEmpty { BriefSettings.AUTO },
            interval = v.int(INTERVAL).seconds,
            saveToNotes = v.flag(SAVE_TO_NOTES),
        )
    }
}
