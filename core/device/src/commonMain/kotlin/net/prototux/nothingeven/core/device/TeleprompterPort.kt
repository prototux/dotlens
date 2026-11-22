package net.prototux.nothingeven.core.device

import kotlinx.coroutines.flow.Flow
import kotlin.time.Duration

/** Manual: the wearer scrolls. Auto: the device scrolls at a speed. Ai: the phone follows the speaker. */
enum class TeleprompterMode { Manual, Auto, Ai }

/** A script the device can list; [id] comes back in [TeleprompterRequest.Select]. */
data class TeleprompterScript(val id: String, val title: String)

/**
 * One script to show. Positions are character offsets into [text]; the port lays the text out for its display.
 * [wordsPerMinute] sets the [TeleprompterMode.Auto] speed.
 */
data class TeleprompterStart(
    val text: String,
    val mode: TeleprompterMode,
    val wordsPerMinute: Int,
    val countdown: Duration,
    val startAt: Int = 0,
)

/** What the wearer did in the device's Teleprompt app. */
sealed interface TeleprompterRequest {
    /** The app opened and wants the script list ([TeleprompterPort.list]). */
    data object ListScripts : TeleprompterRequest
    data class Select(val id: String) : TeleprompterRequest

    /** The wearer scrolled: the top visible line starts at character [position]. */
    data class Scrolled(val position: Int) : TeleprompterRequest

    /** The wearer switched mode on the device; already acknowledged by the port. */
    data class ModeSwitched(val mode: TeleprompterMode) : TeleprompterRequest
    data object Paused : TeleprompterRequest
    data object Resumed : TeleprompterRequest
    data object Closed : TeleprompterRequest
}

/** The device's native teleprompter. The device pulls the pages of the started script by itself. */
interface TeleprompterPort : Port {
    val requests: Flow<TeleprompterRequest>

    /** The device's script list (it shows a limited number); [mode] is the mode its menu offers first. */
    suspend fun list(scripts: List<TeleprompterScript>, mode: TeleprompterMode): PortResult

    suspend fun start(start: TeleprompterStart): PortResult

    /** [TeleprompterMode.Ai]: the speaker reached character [position] of the script. */
    suspend fun follow(position: Int): PortResult

    suspend fun stop(): PortResult

    companion object Key : PortKey<TeleprompterPort>("teleprompter")
}
