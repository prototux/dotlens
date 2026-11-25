package net.prototux.nothingeven.core.features.evenai.tools

import net.prototux.nothingeven.core.device.CardValue
import net.prototux.nothingeven.core.device.GlassesNotification
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.NotificationPort
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.SettingChange
import net.prototux.nothingeven.core.device.SettingsPort
import net.prototux.nothingeven.core.device.SkillCard
import net.prototux.nothingeven.core.link.LinkState

/**
 * Battery, display and Do-Not-Disturb tools, ported from evenapp v1 `python/eveng2/lapin/tools.py`. `g2_hud_position`
 * is left out: :core:device has no HUD height/depth setting yet.
 */
internal object SettingTools {
    /** Brightness for a relative change when the glasses never reported one. Ours. */
    private const val UNKNOWN_BRIGHTNESS = 50

    /** v1 `BRIGHT` intent: "brighter"/"dimmer" moves by a quarter. */
    const val STEP = 25

    fun of(ctx: ToolContext): List<Tool> = buildList {
        add(Tool(spec("g2_battery", "Battery and connection state of the glasses."), { battery(ctx) }))
        ctx.settings?.let { s ->
            add(Tool(brightnessSpec, { brightness(s, ctx.cards, it) }))
            add(Tool(headUpSpec, { headUp(s, it) }))
            add(Tool(silentSpec, { args -> silent(s, args) }))
        }
        ctx.notifications?.let { n -> add(Tool(notifySpec, { notify(n, ctx, it) })) }
    }

    private val brightnessSpec = spec(
        "g2_brightness", "Set or read the glasses' display brightness. Without arguments it reads.",
        int("level", "0=off .. 100=max", 0, 100),
        int("step", "relative change instead of a level, e.g. 25 or -25", -100, 100),
        bool("auto", "use the ambient-light auto mode"),
        silent = true,
    )
    private val headUpSpec = spec(
        "g2_head_up", "Turn the head-up display on/off, and set its trigger angle.",
        bool("on", "turn head-up on or off"), int("angle", "sensitivity angle 0-100", 0, 100),
        silent = true,
    )
    private val silentSpec = spec(
        "g2_silent", "Do-not-disturb on the glasses: notifications stay hidden.",
        bool("on", "true = silence, false = allow notifications", required = true),
        silent = true,
    )
    private val notifySpec = spec(
        "g2_show_notification", "Show a notification popup on the glasses.",
        text("title", "short title"), text("message", "body text"),
        silent = true,
    )

    private fun battery(ctx: ToolContext): ToolResult {
        val s = ctx.status()
        val parts = buildList {
            s.battery[Lens.Left]?.let { add("left lens $it%") }
            s.battery[Lens.Right]?.let { add("right lens $it%") }
            s.caseBattery?.let { add("case $it%") }
            s.charging?.let { add(if (it) "charging" else "not charging") }
            val up = Lens.entries.all { s.links[it] == LinkState.Ready || s.links[it] == LinkState.Probing }
            add(if (up) "connected" else "not connected")
        }
        return ToolResult.ok(parts.joinToString(", "))
    }

    private suspend fun brightness(port: SettingsPort, cards: CardHost, a: ToolArgs): ToolResult {
        val current = port.settings.value
        if (!a.has("level") && !a.has("step") && !a.has("auto")) {
            val level = current?.brightness?.let { "$it%" } ?: "unknown"
            return ToolResult.ok("brightness $level, auto ${current?.autoBrightness ?: "unknown"}")
        }
        val base = current?.brightness ?: UNKNOWN_BRIGHTNESS
        val level = (a.int("level") ?: (base + (a.int("step") ?: 0))).coerceIn(0, 100)
        val auto = a.bool("auto") ?: false
        val r = port.apply(SettingChange.Brightness(level, auto))
        if (r == PortResult.Ok) cards.show { SkillCard.Value(it, "Brightness $level%", CardValue.Brightness(level)) }
        return r.toTool(if (auto) "auto brightness on" else "brightness set to $level%")
    }

    private suspend fun headUp(port: SettingsPort, a: ToolArgs): ToolResult {
        val current = port.settings.value
        val on = a.bool("on") ?: current?.headUpEnabled ?: true
        // One message carries both values; without a known angle the wearer must give one.
        val angle = a.int("angle") ?: current?.headUpAngle
            ?: return ToolResult.error("the head-up angle is unknown; give an angle 0-100")
        return port.apply(SettingChange.HeadUp(on, angle.coerceIn(0, 100))).toTool("head-up ${if (on) "on" else "off"}, angle $angle")
    }

    private suspend fun silent(port: SettingsPort, a: ToolArgs): ToolResult {
        val on = a.bool("on") ?: true
        return port.apply(SettingChange.SilentMode(on)).toTool(if (on) "do not disturb on" else "do not disturb off")
    }

    private suspend fun notify(port: NotificationPort, ctx: ToolContext, a: ToolArgs): ToolResult {
        val title = a.text("title") ?: a.text("message") ?: return ToolResult.error("no text given")
        val now = ctx.clock.now()
        val n = GlassesNotification(now.toEpochMilliseconds(), APP_ID, APP_NAME, title, a.text("message").orEmpty(), now)
        return port.notify(n).toTool("shown: $title")
    }

    private const val APP_ID = "net.prototux.nothingeven.evenai"
    private const val APP_NAME = "Even AI"
}
