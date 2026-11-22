package net.prototux.nothingeven.device.g2.navigate

import g2.common.eErrorCode
import g2.navigation.Navigation_Cmd_list
import g2.navigation.navigation_main_msg_ctx
import net.prototux.nothingeven.core.device.navigate.NavigationRequest

/**
 * Glasses-to-phone Navigate traffic (`PROTOCOL_NATIVE.md` §7: the notifies are cmds 1, 4, 13, 14, 15, 16, 17;
 * 2.4.1 adds 18 and 20). Ported from evenapp v1 `native/navigation.py` `on_packet`.
 */
internal object NavigationInbound {
    /** The wearer's action in a notify, or null for one the phone does not act on. */
    fun request(p: navigation_main_msg_ctx): NavigationRequest? = when (p.cmd) {
        Navigation_Cmd_list.OS_NOTIFY_MENU_STARTUP_REQUEST_LOCATION_LIST -> NavigationRequest.DestinationsWanted
        Navigation_Cmd_list.OS_NOTIFY_LOCATION_SELECTED -> p.selectIndex.let {
            NavigationRequest.DestinationPicked(it?.locationIndex ?: 0, it?.locationName.orEmpty())
        }
        Navigation_Cmd_list.OS_NOTIFY_EXIT, Navigation_Cmd_list.OS_NOTIFY_REQUEST_END_SESSION -> NavigationRequest.Exited
        Navigation_Cmd_list.OS_NOTIFY_COMPASS_CHANGED -> p.compassMsg?.let { NavigationRequest.Compass(it.compassIndex) }
        Navigation_Cmd_list.OS_NOTIFY_REVIEW_CHANGED -> p.viewMsg?.let { NavigationRequest.ViewChanged(it.viewIndex) }
        Navigation_Cmd_list.OS_NOTIFY_REQUEST_SWITCH_TRANSPORT_METHOD ->
            p.swtichTransportMethodMsg?.let { NavigationRequest.TravelModeWanted(it.navigateMethod) }
        else -> null
    }

    /**
     * The error code of a reply: "every P->G command is answered with the same cmd, the same magic and an
     * errorCode in its payload field" (§7, DECODED from the firmware builders). Null when it reports success.
     */
    fun replyError(p: navigation_main_msg_ctx): eErrorCode? {
        val code = p.extMsg?.errorCode ?: p.list?.errorCode ?: p.info?.errorCode ?: p.miniMapData?.errorCode
            ?: p.maxMapData?.errorCode ?: eErrorCode.SUCCESS
        return code.takeIf { it != eErrorCode.SUCCESS }
    }
}
