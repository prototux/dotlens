package net.prototux.nothingeven.core.sim

/**
 * SID 1, the native dashboard (`PROTOCOL_NATIVE.md` §2; field numbers from `proto/g2/dashboard.proto`).
 * Hardware facts modelled from §2.2 and the v1 README "Corrected after the first hardware report": the weather
 * temperature and stock prices must be protobuf floats (a double makes the whole push fail with
 * PARAMETER_ERROR), news through `rNewsWidget` is rejected, news goes through the cmd 7 / cmd 9 FIFO flow.
 */
internal class DashboardService(private val fw: G2Firmware) {
    fun handle(req: Request): List<Reply> = when (req.command) {
        CMD_RECEIVE -> receive(req)
        CMD_REQUEST_NEWS_INFO -> {
            fw.update { v -> v.copy(dashboard = v.dashboard.copy(newsSlotRequests = v.dashboard.newsSlotRequests + 1)) }
            // Hardware test 1 (fw 2.4.0.24) answered 0, absent on the wire, every time, also right after a clear-all:
            // modelled as the count of stored news (`DeviceResponseNewsInfo{totalNewsCount, newsId}`), inferred.
            val stored = fw.view.value.dashboard.news.keys.sorted()
            val info = PbWriter().apply { if (stored.isNotEmpty()) varint(1, stored.size) }
            stored.forEach { info.varint(2, it) }
            listOf(reply(req, CMD_RESPONSE_NEWS_INFO, NEWS_INFO_FIELD, info))
        }
        CMD_SEND_NEWS -> news(req)
        CMD_CLEAR_ALL -> {
            // §2.4: wipes at least news; schedule and stock are INFERRED from the name.
            fw.update {
                val d = it.dashboard
                it.copy(dashboard = d.copy(news = emptyMap(), schedule = emptyMap(), stocks = emptyMap(), clears = d.clears + 1))
            }
            listOf(reply(req, CMD_CLEAR_ALL_DONE, CLEAR_DONE_FIELD, PbWriter().varint(1, 1)))
        }
        else -> fw.unmodelled(req)
    }

    /** cmd 2, `DashboardReceiveFromApp` in f4; answered by cmd 1 `{packageId, flag}` in f3. */
    private fun receive(req: Request): List<Reply> {
        val push = req.fields.message(RECEIVE_FIELD) ?: return fw.drop(req.peer, req.service, DropReason.Malformed)
        val packageId = push.int(1) ?: 0
        val content = push.message(3)
        val ok = content?.let(::applyContent) ?: true
        fw.update { v ->
            val d = v.dashboard
            v.copy(dashboard = d.copy(pushes = d.pushes + 1, rejected = d.rejected + if (ok) 0 else 1))
        }
        val flag = if (ok) FLAG_SUCCESS else FLAG_PARAMETER_ERROR
        return listOf(reply(req, CMD_RESPOND, RESPOND_FIELD, PbWriter().varint(1, packageId).varint(2, flag)))
    }

    /** Applies a `DashboardContent`; false when the firmware would reject the whole push. */
    private fun applyContent(content: List<PbField>): Boolean {
        val weather = content.message(1)?.message(1)
        val widgets = content.message(2)
        if (weather != null && weather.notFloat(1)) return false
        if (widgets?.message(1) != null) return false // rNewsWidget: PARAMETER_ERROR on current firmware
        val stock = widgets?.message(2)?.message(3)
        if (stock != null && (stock.notFloat(4) || stock.notFloat(5))) return false
        var d = fw.view.value.dashboard
        weather?.let { w ->
            d = d.copy(
                weather = DashboardView.Weather(w.float(1) ?: 0f, w.int(2) ?: 0, w.int(3) ?: 0, w.varint(4) ?: 0L, w.string(5).orEmpty()),
            )
        }
        widgets?.message(3)?.let { s ->
            val item = s.message(3)?.let {
                DashboardView.ScheduleItem(it.int(1) ?: 0, it.string(2).orEmpty(), it.string(3).orEmpty(), it.string(4).orEmpty())
            }
            d = d.copy(schedule = paged(d.schedule, s.int(1) ?: 0, s.int(2) ?: 0, item))
        }
        widgets?.message(2)?.let { s ->
            val item = s.message(3)?.let(::stockItem)
            d = d.copy(stocks = paged(d.stocks, s.int(1) ?: 0, s.int(2) ?: 0, item))
        }
        val result = d
        fw.update { it.copy(dashboard = result) }
        return true
    }

    private fun stockItem(s: List<PbField>): DashboardView.StockItem {
        // 2.4.1 types darkPrice as one float; v1 sent a packed copy of the series there. What the firmware does with
        // that is unknown, so the sim only notes it.
        if (s.hasOtherWireType(15, WIRE_FIXED32)) fw.note(null, "stock ${s.string(1)}: darkPrice is not a single float")
        val chart = s.floats(16).orEmpty()
        val total = s.int(14) ?: 0
        if (total != chart.size) fw.note(null, "stock ${s.string(1)}: pointTotal $total for ${chart.size} points")
        return DashboardView.StockItem(
            code = s.string(1).orEmpty(),
            price = s.float(5),
            changePercent = s.float(4),
            name = s.string(6).orEmpty(),
            market = s.string(2).orEmpty(),
            trend = s.int(13) ?: 0,
            referencePrice = s.float(15),
            chart = chart,
        )
    }

    /** A float field sent with another wire type (a double): the LIVE rejection rule. */
    private fun List<PbField>.notFloat(field: Int): Boolean = has(field) && float(field) == null

    /** §2.3 paging: slot `num` of `total`; a new total drops slots beyond it, a missing item only trims. */
    private fun <T> paged(old: Map<Int, T>, total: Int, num: Int, item: T?): Map<Int, T> {
        val kept = old.filterKeys { it < total }
        return if (item != null && num < total) kept + (num to item) else kept
    }

    /**
     * cmd 9, `AppSendNewsData` in f11 (§2.2): f2 sessionStatus, f3 total, f4 slot index, f5 id, f6 title, f8 source,
     * f9 content. sessionStatus 1 is the empty send (v1): no articles left.
     */
    private fun news(req: Request): List<Reply> {
        val n = req.fields.message(SEND_NEWS_FIELD) ?: return fw.drop(req.peer, req.service, DropReason.Malformed)
        if ((n.int(2) ?: 0) == SESSION_EMPTY) {
            fw.update { v -> v.copy(dashboard = v.dashboard.copy(news = emptyMap())) }
        } else {
            val item = DashboardView.NewsItem(n.int(5) ?: 0, n.string(6).orEmpty(), n.string(8).orEmpty(), n.string(9).orEmpty())
            val total = n.int(3) ?: 0
            val slot = n.int(4) ?: 0
            fw.update { v -> v.copy(dashboard = v.dashboard.copy(news = paged(v.dashboard.news, total, slot, item))) }
        }
        // §2.2 step 4: cmd 10, f12 field 5 newsStatus 0 = stored.
        return listOf(reply(req, CMD_NEWS_STORED, NEWS_STORED_FIELD, PbWriter().varint(5, 0)))
    }

    private fun reply(req: Request, cmd: Int, field: Int, body: PbWriter): Reply {
        val out = PbWriter().varint(1, cmd)
        req.msgId?.let { out.varint(2, it) }
        return Reply(G2Svc.reply(G2Svc.DASHBOARD), out.msg(field, body).toByteArray(), fw.timings.nativeAck)
    }

    private companion object {
        const val CMD_RESPOND = 1
        const val CMD_RECEIVE = 2
        const val CMD_REQUEST_NEWS_INFO = 7
        const val CMD_RESPONSE_NEWS_INFO = 8
        const val CMD_SEND_NEWS = 9
        const val CMD_NEWS_STORED = 10
        const val CMD_CLEAR_ALL = 13
        const val CMD_CLEAR_ALL_DONE = 14
        const val RESPOND_FIELD = 3
        const val RECEIVE_FIELD = 4
        const val NEWS_INFO_FIELD = 10
        const val SEND_NEWS_FIELD = 11
        const val NEWS_STORED_FIELD = 12
        const val CLEAR_DONE_FIELD = 16
        const val FLAG_SUCCESS = 0
        const val FLAG_PARAMETER_ERROR = 1
        const val SESSION_EMPTY = 1
    }
}
