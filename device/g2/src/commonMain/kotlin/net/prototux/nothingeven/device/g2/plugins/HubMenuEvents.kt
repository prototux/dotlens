package net.prototux.nothingeven.device.g2.plugins

import g2.evenhub.EvenHub_Cmd_List
import g2.evenhub.evenhub_main_msg_ctx
import kotlin.time.Duration
import kotlin.time.Instant
import net.prototux.nothingeven.core.device.GlassesEvent

/**
 * The wearer picked a phone-owned menu entry: `e0 {1:17, 20:{1:itemAppId}}` (`OS_NOTIFY_MENU_STARTUP_PACKET`,
 * `MenuStartUpEvent.widgetId`; `PROTOCOL_NATIVE.md` §3.3, VERIFIED in [M]). Both lenses send it, so the copy is
 * dropped. The failure answer (`APP_RESPONSE_MENU_STARTUP_FAILED_PACKET`, cmd 18) is not sent yet.
 */
class HubMenuEvents(private val window: Duration) {
    private var last: Pair<Int, Instant>? = null

    /** The event for [body], or null when it is not a menu start or repeats the last one within [window]. */
    fun opened(body: evenhub_main_msg_ctx, now: Instant): GlassesEvent.HubAppOpened? {
        if (body.Cmd != EvenHub_Cmd_List.OS_NOTIFY_MENU_STARTUP_PACKET) return null
        val token = body.MenuStartEv?.widgetId ?: return null
        val previous = last
        if (previous != null && previous.first == token && now - previous.second < window) return null
        last = token to now
        return GlassesEvent.HubAppOpened(token)
    }

    companion object {
        fun isMenuStart(body: evenhub_main_msg_ctx): Boolean = body.Cmd == EvenHub_Cmd_List.OS_NOTIFY_MENU_STARTUP_PACKET
    }
}
