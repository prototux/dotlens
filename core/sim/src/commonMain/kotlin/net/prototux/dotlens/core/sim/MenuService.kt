package net.prototux.nothingeven.core.sim

/**
 * SID 3, the launcher (`PROTOCOL_NATIVE.md` §3; `proto/g2/menu.proto`): APP_SEND_MENU_INFO (cmd 0, f3
 * `MenuInfoSend{1 total, 2 repeated item}`), item `{1 type, 2 icon, 3 name, 4 appId}`. Modelled rules (LIVE):
 * a built-in entry (type 0) with a name or icon, or with an app id the firmware does not know, is drawn as `---`;
 * the list should hold 5 to 10 entries.
 */
internal class MenuService(private val fw: G2Firmware) {
    fun handle(req: Request): List<Reply> = when (req.command ?: CMD_SEND_MENU_INFO) {
        CMD_SEND_MENU_INFO -> setMenu(req)
        else -> fw.unmodelled(req)
    }

    private fun setMenu(req: Request): List<Reply> {
        val send = req.fields.message(SEND_FIELD) ?: return fw.drop(req.peer, req.service, DropReason.Malformed)
        val items = send.messages(2)
        val total = send.int(1) ?: 0
        val problems = buildList {
            if (items.size !in MIN_ITEMS..MAX_ITEMS) add("${items.size} entries, the firmware wants $MIN_ITEMS..$MAX_ITEMS")
            if (total != items.size) add("itemTotalNum $total for ${items.size} entries")
        }
        fw.update { it.copy(menu = MenuView(items.map(::entry), problems)) }
        // OS_RESPONSE_MENU_INFO; respValue's meaning is unknown (§3.4), the sim sends 0.
        val out = PbWriter().varint(1, CMD_RESPONSE_MENU_INFO)
        req.msgId?.let { out.varint(2, it) }
        return listOf(Reply(G2Svc.reply(G2Svc.MENU), out.msg(RESPONSE_FIELD, PbWriter()).toByteArray(), fw.timings.nativeAck))
    }

    private fun entry(item: List<PbField>): MenuEntry {
        val appId = item.int(4) ?: 0
        if ((item.int(1) ?: 0) != BUILT_IN) return MenuEntry(appId, item.string(3) ?: BROKEN)
        val decorated = item.has(2) || item.has(3)
        return MenuEntry(appId, BUILT_IN_NAMES[appId]?.takeUnless { decorated } ?: BROKEN)
    }

    companion object {
        /** The firmware's names for the built-in apps (§3.2 LIVE ids; names from its menu enum). */
        val BUILT_IN_NAMES: Map<Int, String> = mapOf(
            1 to "Dashboard",
            4 to "Notifications",
            5 to "Translate",
            6 to "Teleprompt",
            7 to "Even AI",
            8 to "Navigate",
            11 to "Conversate",
            48 to "Terminal",
            266 to "Silent mode",
        )

        const val BROKEN = "---"
        const val SILENT_MODE_ID = 266

        private const val CMD_SEND_MENU_INFO = 0
        private const val CMD_RESPONSE_MENU_INFO = 1
        private const val SEND_FIELD = 3
        private const val RESPONSE_FIELD = 4
        private const val BUILT_IN = 0
        private const val MIN_ITEMS = 5
        private const val MAX_ITEMS = 10
    }
}
