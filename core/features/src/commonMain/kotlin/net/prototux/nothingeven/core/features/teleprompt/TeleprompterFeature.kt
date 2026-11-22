package net.prototux.nothingeven.core.features.teleprompt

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
import kotlinx.coroutines.launch
import net.prototux.nothingeven.core.device.PortKey
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.TeleprompterMode
import net.prototux.nothingeven.core.device.TeleprompterPort
import net.prototux.nothingeven.core.device.TeleprompterRequest
import net.prototux.nothingeven.core.device.TeleprompterScript
import net.prototux.nothingeven.core.device.TeleprompterStart
import net.prototux.nothingeven.core.device.audio.AudioException
import net.prototux.nothingeven.core.device.audio.AudioIn
import net.prototux.nothingeven.core.features.Feature
import net.prototux.nothingeven.core.features.FeatureContext
import net.prototux.nothingeven.core.features.configName
import net.prototux.nothingeven.core.features.configNames
import net.prototux.nothingeven.core.features.fromConfigName
import net.prototux.nothingeven.core.features.transcribe.CaptionConfig
import net.prototux.nothingeven.core.features.transcribe.LiveCaptions
import net.prototux.nothingeven.core.features.transcribe.speechInput
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema
import net.prototux.nothingeven.core.providers.stt.SttOptions
import net.prototux.nothingeven.core.providers.stt.SttProvider
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Everything the teleprompter uses besides the glasses; the app graph builds it. */
class TeleprompterDeps(
    val scripts: ScriptLibrary,
    /** The phone's or desktop's microphone for AI follow, used when the glasses send no audio. */
    val audioIn: AudioIn? = null,
    /** The configured speech-to-text provider for AI follow, read when following starts. */
    val stt: suspend () -> SttProvider? = { null },
)

/** `[features.teleprompt]`, validated (v1 `teleprompter.mode`, `wpm`). */
data class TeleprompterSettings(
    val mode: TeleprompterMode = TeleprompterMode.Manual,
    val wordsPerMinute: Int = DEFAULT_WPM,
    val countdown: Duration = DEFAULT_COUNTDOWN_S.seconds,
    /** ISO 639-1 code or `auto`, for AI follow's speech to text. */
    val language: String = "auto",
) {
    companion object {
        const val DEFAULT_WPM = 140

        /** v1 always sent 3. */
        const val DEFAULT_COUNTDOWN_S = 3
    }
}

/**
 * Teleprompt (PLAN §4b): the glasses' native teleprompter fed with scripts from the database, in three modes:
 * manual (the wearer scrolls), auto (the glasses scroll at the words-per-minute speed) and AI follow (the user's
 * STT hears the speaker and [ScriptFollower] moves the glasses to the spoken line). A script starts from the
 * glasses' own list or from the phone ([start]); the glasses pull its pages from the port.
 */
class TeleprompterFeature(private val deps: TeleprompterDeps) : Feature {
    override val id = ID
    override val requires: Set<PortKey<*>> = setOf(TeleprompterPort)
    override val settings: SettingsSchema = SCHEMA

    private val commands = Channel<Command>(Channel.UNLIMITED)
    private val showingState = MutableStateFlow<PromptScript?>(null)

    /** The script on the glasses; null while none is. */
    val showing: StateFlow<PromptScript?> = showingState.asStateFlow()

    @Volatile
    private var running = false

    /** Shows script [id] on the glasses, in [mode] or the configured one; false while not running on glasses. */
    fun start(id: Long, mode: TeleprompterMode? = null): Boolean = running && commands.trySend(Command.Start(id, mode)).isSuccess

    fun stop(): Boolean = running && commands.trySend(Command.Stop).isSuccess

    override suspend fun run(ctx: FeatureContext): Unit = coroutineScope {
        val port = ctx.port(TeleprompterPort) ?: return@coroutineScope
        val settings = ctx.settings.map(::parse).stateIn(this)
        val session = Session(ctx, port, settings, this)
        running = true
        try {
            merge(port.requests.map { Command.Glasses(it) }, commands.receiveAsFlow()).collect { session.on(it) }
        } finally {
            running = false
            showingState.value = null
        }
    }

    private sealed interface Command {
        data class Start(val id: Long, val mode: TeleprompterMode?) : Command
        data object Stop : Command
        data class Glasses(val request: TeleprompterRequest) : Command
    }

    private inner class Session(
        private val ctx: FeatureContext,
        private val port: TeleprompterPort,
        private val settings: StateFlow<TeleprompterSettings>,
        private val scope: CoroutineScope,
    ) {
        private var mode = TeleprompterMode.Manual
        private var follower: ScriptFollower? = null
        private var following: Job? = null

        suspend fun on(c: Command) {
            when (c) {
                is Command.Start -> play(c.id, c.mode ?: settings.value.mode)
                Command.Stop -> {
                    ended()
                    port.stop().takeIf { it != PortResult.Ok }?.let { ctx.log("teleprompt: stop: $it") }
                }
                is Command.Glasses -> glasses(c.request)
            }
        }

        private suspend fun glasses(r: TeleprompterRequest) {
            when (r) {
                TeleprompterRequest.ListScripts -> list()
                is TeleprompterRequest.Select -> r.id.toLongOrNull()?.let { play(it, settings.value.mode) }
                    ?: ctx.log("teleprompt: the glasses picked an unknown script '${r.id}'")
                is TeleprompterRequest.Scrolled -> follower?.jumpTo(r.position)
                is TeleprompterRequest.ModeSwitched -> {
                    mode = r.mode
                    if (mode == TeleprompterMode.Ai) follow() else stopFollowing()
                }
                TeleprompterRequest.Paused -> stopFollowing()
                TeleprompterRequest.Resumed -> if (mode == TeleprompterMode.Ai) follow()
                TeleprompterRequest.Closed -> ended()
            }
        }

        private suspend fun list() {
            val scripts = deps.scripts.recent(MAX_LISTED).map { TeleprompterScript(it.id.toString(), it.title) }
            val r = port.list(scripts, settings.value.mode)
            if (r != PortResult.Ok) ctx.log("teleprompt: script list not sent: $r")
        }

        private suspend fun play(id: Long, mode: TeleprompterMode) {
            val script = deps.scripts.script(id) ?: return ctx.log("teleprompt: no script $id")
            ended()
            val s = settings.value
            val r = port.start(TeleprompterStart(script.text, mode, s.wordsPerMinute, s.countdown))
            if (r != PortResult.Ok) return ctx.log("teleprompt: '${script.title}' not started: $r")
            this.mode = mode
            follower = ScriptFollower(script.text)
            showingState.value = script
            deps.scripts.used(id, ctx.clock.now())
            if (mode == TeleprompterMode.Ai) follow()
        }

        private fun ended() {
            stopFollowing()
            follower = null
            showingState.value = null
        }

        private fun follow() {
            val f = follower ?: return
            if (following?.isActive == true) return
            following = scope.launch { listen(f) }
        }

        private fun stopFollowing() {
            following?.cancel()
            following = null
        }

        private suspend fun listen(f: ScriptFollower) {
            val stt = deps.stt() ?: return ctx.log("teleprompt: AI follow needs a speech-to-text provider")
            val mic = speechInput(ctx, deps.audioIn, "teleprompt") ?: return ctx.log("teleprompt: AI follow has no microphone")
            val language = settings.value.language.takeUnless { it == "auto" } ?: ""
            val cfg = CaptionConfig(interim = FOLLOW_INTERIM, options = SttOptions(language = language))
            try {
                LiveCaptions(stt, cfg, ctx.log).captions(mic.capture()).collect { c ->
                    val at = f.heard(c.text) ?: return@collect
                    val r = port.follow(at)
                    if (r != PortResult.Ok) ctx.log("teleprompt: follow not sent: $r")
                }
            } catch (e: AudioException) {
                ctx.log("teleprompt: microphone failed: ${e.message}")
            }
        }
    }

    companion object {
        val ID = FeatureId("teleprompt")
        const val MODE = "mode"
        const val WPM = "wpm"
        const val COUNTDOWN_S = "countdown_s"
        const val LANGUAGE = "language"

        /** The glasses' list holds 20 scripts (`PROTOCOL_NATIVE.md` §4.1 [F]). */
        const val MAX_LISTED = 20

        /** v1 `_follow`: the growing utterance is transcribed every 1.2 s. */
        val FOLLOW_INTERIM: Duration = 1_200.milliseconds

        val SCHEMA = SettingsSchema(
            listOf(
                Feature.enabledField(default = true),
                SettingField(
                    MODE, SettingType.Choice, "Mode",
                    default = SettingValue.Text(TeleprompterMode.Manual.configName()), choices = configNames<TeleprompterMode>(),
                ),
                SettingField(
                    WPM, SettingType.Integer, "Auto-scroll speed (words per minute)",
                    default = SettingValue.Integer(TeleprompterSettings.DEFAULT_WPM.toLong()), range = 30.0..400.0,
                ),
                SettingField(
                    COUNTDOWN_S, SettingType.Integer, "Countdown (s)",
                    default = SettingValue.Integer(TeleprompterSettings.DEFAULT_COUNTDOWN_S.toLong()), range = 0.0..10.0,
                ),
                SettingField(LANGUAGE, SettingType.Text, "Language (AI follow)", default = SettingValue.Text("auto")),
            ),
        )

        fun parse(v: SettingValues) = TeleprompterSettings(
            mode = fromConfigName<TeleprompterMode>(v.text(MODE)) ?: TeleprompterMode.Manual,
            wordsPerMinute = v.int(WPM).toInt(),
            countdown = v.int(COUNTDOWN_S).seconds,
            language = v.text(LANGUAGE).trim().lowercase().ifEmpty { "auto" },
        )
    }
}
