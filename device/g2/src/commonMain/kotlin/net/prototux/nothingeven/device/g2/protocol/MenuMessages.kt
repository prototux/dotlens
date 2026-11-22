package net.prototux.nothingeven.device.g2.protocol

import g2.menu.MenuInfoSend
import g2.menu.Menu_Cmd_List
import g2.menu.Menu_Item_Ctx
import g2.menu.meun_main_msg_ctx
import net.prototux.nothingeven.core.device.NativeApp

/**
 * The firmware's built-in launcher entries and their `itemAppId` (`PROTOCOL_NATIVE.md` §3.2, every one LIVE;
 * v1 `MENU_APPS`). The glasses draw their names and icons themselves. [SilentMode] is a toggle, not an app:
 * 266 is a menu id, not a service id.
 */
enum class G2MenuApp(val appId: Int) {
    Dashboard(1),
    Notifications(4),
    Translate(5),
    Teleprompt(6),
    EvenAi(7),
    Navigate(8),
    Conversate(11),
    Terminal(48),
    SilentMode(266),
    ;

    companion object {
        /** Same names as the device-neutral list, so the mapping is by name. */
        fun of(app: NativeApp): G2MenuApp = valueOf(app.name)
    }
}

/** The launcher list (SID 3, `meun_main_msg_ctx`, `PROTOCOL_NATIVE.md` §3). */
object MenuMessages {
    /** The firmware wants 5 to 10 entries (§3.1, VERIFIED; v1 `MENU_MIN`/`MENU_MAX`). */
    const val MIN_ITEMS = 5
    const val MAX_ITEMS = 10

    /** `itemType` of a built-in entry (§3.2). */
    const val BUILT_IN = 0

    /** v1 `MENU_DEFAULT_ORDER`: where a short list is topped up from. */
    val DEFAULT_ORDER: List<G2MenuApp> = G2MenuApp.entries

    /**
     * What goes on the wire for [requested]: duplicates dropped, order kept, topped up from [DEFAULT_ORDER] to
     * [MIN_ITEMS] and cut at [MAX_ITEMS] (v1 `menu_info`).
     */
    fun layout(requested: List<G2MenuApp>): List<G2MenuApp> {
        val apps = requested.distinct().toMutableList()
        for (app in DEFAULT_ORDER) {
            if (apps.size >= MIN_ITEMS) break
            if (app !in apps) apps += app
        }
        return apps.take(MAX_ITEMS)
    }

    /**
     * APP_SEND_MENU_INFO with built-in entries only. A built-in entry is exactly `{itemType 0, itemAppId}`: a name
     * or icon on it makes the launcher show `---` (LIVE, v1 README "Corrected after the first hardware report").
     * Wire omits the zero `itemType` and command, which decode the same.
     */
    fun menu(msgId: Int, apps: List<G2MenuApp>): ByteArray {
        require(apps.size in MIN_ITEMS..MAX_ITEMS) { "${apps.size} menu entries, the firmware wants $MIN_ITEMS..$MAX_ITEMS" }
        return meun_main_msg_ctx(
            Cmd = Menu_Cmd_List.APP_SEND_MENU_INFO,
            MagicRandom = msgId,
            sendData = MenuInfoSend(
                itemTotalNum = apps.size,
                item = apps.map { Menu_Item_Ctx(itemType = BUILT_IN, itemAppId = it.appId) },
            ),
        ).encode()
    }
}
