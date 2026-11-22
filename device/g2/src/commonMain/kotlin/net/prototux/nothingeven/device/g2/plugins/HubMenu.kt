package net.prototux.nothingeven.device.g2.plugins

import g2.menu.MenuInfoSend
import g2.menu.Menu_Cmd_List
import g2.menu.Menu_Item_Ctx
import g2.menu.meun_main_msg_ctx
import net.prototux.nothingeven.core.device.plugins.HubMenuEntry
import net.prototux.nothingeven.device.g2.protocol.G2MenuApp
import net.prototux.nothingeven.device.g2.protocol.MenuMessages

/**
 * The launcher with phone-owned entries next to the built-ins (`PROTOCOL_NATIVE.md` §3.1, §3.3). A third-party
 * entry is `{itemType 1, iconNum, itemName <= 15 chars, itemAppId}` (VERIFIED in another implementation, [M]);
 * picking it sends `e0 {1:17, 20:{1:itemAppId}}` ([HubMenuEvents]). Built-ins stay exactly
 * `{itemType 0, itemAppId}`: anything more makes the launcher show `---` (LIVE).
 */
object HubMenu {
    const val HUB_ITEM = 1

    /** §3.1: only `iconNum = 1` is used in live code; no table maps numbers to glyphs (probe needed). */
    const val ICON = 1

    /** §3.1: at most 15 characters. */
    const val MAX_NAME = 15

    data class Layout(val builtIns: List<G2MenuApp>, val hub: List<HubMenuEntry>) {
        val size: Int get() = builtIns.size + hub.size
    }

    /**
     * [hub] entries are kept (up to the firmware's 10) and built-ins fill the remaining room in the user's order;
     * a short list is topped up with built-ins to the firmware's minimum of 5 ([MenuMessages.layout]'s rules).
     */
    fun layout(requested: List<G2MenuApp>, hub: List<HubMenuEntry>): Layout {
        val entries = hub.distinctBy { it.token }.take(MenuMessages.MAX_ITEMS)
        val builtIns = requested.distinct().take(MenuMessages.MAX_ITEMS - entries.size).toMutableList()
        for (app in MenuMessages.DEFAULT_ORDER) {
            if (builtIns.size + entries.size >= MenuMessages.MIN_ITEMS) break
            if (app !in builtIns) builtIns += app
        }
        return Layout(builtIns, entries)
    }

    /** APP_SEND_MENU_INFO; with no [Layout.hub] entries the same frame as [MenuMessages.menu]. */
    fun menu(msgId: Int, layout: Layout): ByteArray {
        require(layout.size in MenuMessages.MIN_ITEMS..MenuMessages.MAX_ITEMS) {
            "${layout.size} menu entries, the firmware wants ${MenuMessages.MIN_ITEMS}..${MenuMessages.MAX_ITEMS}"
        }
        val items = layout.builtIns.map { Menu_Item_Ctx(itemType = MenuMessages.BUILT_IN, itemAppId = it.appId) } +
            layout.hub.map { Menu_Item_Ctx(itemType = HUB_ITEM, iconNum = ICON, itemName = it.name.take(MAX_NAME), itemAppId = it.token) }
        return meun_main_msg_ctx(
            Cmd = Menu_Cmd_List.APP_SEND_MENU_INFO,
            MagicRandom = msgId,
            sendData = MenuInfoSend(itemTotalNum = items.size, item = items),
        ).encode()
    }
}
