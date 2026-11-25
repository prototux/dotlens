package net.prototux.nothingeven.device.g2.link

import net.prototux.nothingeven.core.link.LinkMode
import net.prototux.nothingeven.core.link.ReviveStep

/**
 * The G2's init and revive steps. The link engine runs [INIT] after the first negotiation and the [REVIVE]
 * list after every reconnect; the driver maps each step to frames ([InitSequence]) and stops at the first
 * failure (fix 10). A step that does not apply to a lens (e.g. pipe role on the left) passes there.
 */
object G2Steps {
    val AUTH = ReviveStep("auth")
    val PIPE_ROLE = ReviveStep("pipe_role")
    val TIME_SYNC = ReviveStep("time_sync")
    val ONBOARDING_FINISH = ReviveStep("onboarding_finish")
    val SYNC_INFO = ReviveStep("sync_info")
    val DEVICE_INFO = ReviveStep("device_info")
    val RING_REGISTER = ReviveStep("ring_register")
    /** SID 4 NOTIFICATION_CTRL: notifications on, auto display, display time, DND (I113). */
    val NOTIFICATION_CTRL = ReviveStep("notification_ctrl")

    /** SID 4 whitelist switch, then the whitelist file (always with this app's own id) (I113). */
    val NOTIFICATION_WHITELIST = ReviveStep("notification_whitelist")
    val DASHBOARD = ReviveStep("dashboard")
    val MENU = ReviveStep("menu")
    val HUB_RELAYOUT = ReviveStep("hub_relayout")

    /** Re-arms the microphone if something listens: it dies with the page, so it runs after [HUB_RELAYOUT]. */
    val MIC = ReviveStep("mic")

    /**
     * Prelude for a freshly reset G2 (D12), in the official order (`G2_BLE_PROTOCOL.md` §4) restricted to the
     * steps this driver can build, plus v1's onboarding FINISH and sync-info request. Not sent: the app
     * catalog (`03-20`, feature-owned menu), `30-20`/`10-20`/`81-20`/`20-20` (purpose unknown), the universe
     * settings (`09-20 f9`). The `04-20` the official app sends on every connect is NotificationControl, sent as
     * [NOTIFICATION_CTRL]: without it the firmware drops every notification (hardware test 1, I113).
     */
    val INIT: List<ReviveStep> = listOf(
        AUTH, PIPE_ROLE, TIME_SYNC, ONBOARDING_FINISH, SYNC_INFO, DEVICE_INFO, RING_REGISTER, NOTIFICATION_CTRL, NOTIFICATION_WHITELIST,
    )

    /**
     * After a reconnect: the prelude again, then the state the firmware may have lost (PLAN §2.2 fix 15). Each
     * re-send stays until a capture shows the firmware keeps it (the menu is said to persist, `PROTOCOL_NATIVE.md`
     * §3.1, from a firmware log string only).
     */
    private val REVIVE_NATIVE: List<ReviveStep> =
        listOf(AUTH, PIPE_ROLE, TIME_SYNC, SYNC_INFO, RING_REGISTER, NOTIFICATION_CTRL, NOTIFICATION_WHITELIST, MENU, DASHBOARD, DEVICE_INFO)

    val REVIVE: Map<LinkMode, List<ReviveStep>> = mapOf(
        LinkMode.Native to REVIVE_NATIVE,
        LinkMode.Hub to REVIVE_NATIVE + HUB_RELAYOUT + MIC,
    )
}
