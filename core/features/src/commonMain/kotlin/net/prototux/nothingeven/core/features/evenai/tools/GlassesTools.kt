package net.prototux.nothingeven.core.features.evenai.tools

import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.nothingeven.core.device.GlassesNotification
import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.NotificationPort
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.SettingsPort
import net.prototux.nothingeven.core.features.evenai.LocalTime
import net.prototux.nothingeven.core.providers.calendar.CalendarProvider
import net.prototux.nothingeven.core.providers.search.SearchProvider
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** What the tools of one turn reach. Null ports and absent apps take their tools away. */
class ToolContext(
    val settings: SettingsPort?,
    val notifications: NotificationPort?,
    val status: () -> GlassesStatus,
    val apps: AppActions,
    val cards: CardHost,
    val calendars: List<CalendarProvider> = emptyList(),
    val search: SearchProvider? = null,
    /** Null keeps notification texts away from the assistant (the user's choice). */
    val recentNotifications: (() -> List<GlassesNotification>)? = null,
    val clock: Clock,
    val local: LocalTime,
)

internal class Tool(val spec: ToolSpec, val run: suspend (ToolArgs) -> ToolResult)

/**
 * The 21 `g2_` device tools of evenapp v1 (`docs/LAPIN.md` §2, ported from evenapp v1 `python/eveng2/lapin/tools.py`)
 * where this device and app support them, plus ours: `g2_open_app`, `calendar_events`, `recent_notifications`
 * and `web_search`. A result is shown as a skill card where one fits.
 */
class GlassesTools(ctx: ToolContext) : DeviceTools {
    private val tools: Map<String, Tool> =
        (SettingTools.of(ctx) + AppTools.of(ctx) + PhoneTools.of(ctx)).associateBy { it.spec.name }

    override val specs: List<ToolSpec> = tools.values.map { it.spec }

    override suspend fun call(name: String, args: ToolArgs): ToolResult {
        val tool = tools[name] ?: return ToolResult.error("the glasses have no action named $name")
        return try {
            withTimeoutOrNull(TOOL_TIMEOUT) { tool.run(args) } ?: ToolResult.error("$name took longer than $TOOL_TIMEOUT")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The model gets a plain error instead of an exception it never hears about (v1 `call`).
            ToolResult.error("$name failed: ${e::class.simpleName}: ${e.message}")
        }
    }

    companion object {
        /** v1: the lapin server waits 20 s for a `tool_result`; we answer inside 18. */
        val TOOL_TIMEOUT: Duration = 18.seconds
    }
}

internal fun spec(name: String, description: String, vararg params: ToolParam, silent: Boolean = false) =
    ToolSpec(name, description, params.toList(), silent = silent)

internal fun int(name: String, description: String, min: Int? = null, max: Int? = null, required: Boolean = false) =
    ToolParam(name, ParamType.Integer, description, required, min, max)

internal fun bool(name: String, description: String, required: Boolean = false) =
    ToolParam(name, ParamType.Boolean, description, required)

internal fun text(name: String, description: String, required: Boolean = false, choices: List<String> = emptyList()) =
    ToolParam(name, ParamType.Text, description, required, choices = choices)

internal fun PortResult.toTool(done: String): ToolResult = when (this) {
    PortResult.Ok -> ToolResult.ok(done)
    PortResult.NotConnected -> ToolResult.error("the glasses are not connected")
    PortResult.Unsupported -> ToolResult.error("these glasses cannot do that")
    PortResult.Cancelled -> ToolResult.error("cancelled")
    is PortResult.Rejected -> ToolResult.error("the glasses refused: $detail")
}
