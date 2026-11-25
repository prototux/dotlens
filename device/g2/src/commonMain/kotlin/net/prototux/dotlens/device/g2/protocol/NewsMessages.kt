package net.prototux.nothingeven.device.g2.protocol

import g2.dashboard.AppRequestDeviceNewsInfo
import g2.dashboard.AppSendNewsData
import g2.dashboard.DashboardDataPackage
import g2.dashboard.eDashboardCommandId

/**
 * The V3 news flow on the dashboard (SID 1, `PROTOCOL_NATIVE.md` §2.2): ask how many FIFO slots the glasses want
 * (cmd 7, answered by cmd 8), then fill slot 0..n-1 with one `AppSendNewsData` each (cmd 9, answered by cmd 10).
 * News through `rNewsWidget` is rejected with PARAMETER_ERROR on current firmware (LIVE, v1 README "Corrected
 * after the first hardware report").
 */
object NewsMessages {
    /**
     * §2.2 step 2: "usually 5". Sent when the glasses report no count or 0 (fw 2.4.0.24 always answered 0,
     * hardware test 1). Unverified on hardware as a FIFO size.
     */
    const val DEFAULT_SLOTS = 5

    /** v1 `dashboard_news_article` caps; the firmware limits are unverified on hardware. */
    const val TITLE_MAX = 120
    const val SOURCE_MAX = 40
    const val CONTENT_MAX = 1500

    /** `sessionStatus`: 0 while the FIFO has slots, 1 for the empty/clear send (v1). Unverified on hardware. */
    const val SESSION_FILLING = 0
    const val SESSION_EMPTY = 1

    /** `AppRequestDeviceNewsInfo{1:1}` of §2.2 step 1; the meaning of the 1 is unknown. */
    private const val SLOT_REQUEST_CMD = 1

    /** cmd 7 APP_REQUEST_NEWS_INFO: "how many news slots do you want?" */
    fun slotRequest(msgId: Int): ByteArray =
        DashboardDataPackage(
            commandId = eDashboardCommandId.APP_REQUEST_NEWS_INFO,
            magicRandom = msgId,
            ReqNewsInfo = AppRequestDeviceNewsInfo(cmd = SLOT_REQUEST_CMD),
        ).encode()

    /**
     * The count of a reply: V3 cmd 8 at f10 (`totalNewsCount`; 0 when absent, proto3), or V2's cmd 6 at f8. Null
     * when the reply carries neither, e.g. a plain ack.
     */
    fun slotCount(reply: DashboardDataPackage): Int? = reply.ResNewsInfo?.totalNewsCount ?: reply.ResNewsMsg?.count

    /**
     * cmd 9 APP_SEND_NEWS_DATA: one article in slot [index]. [total] is the slot count the glasses reported, the
     * same for the whole batch (v1), and the news id is the slot index. [reportTimeMs] is epoch milliseconds:
     * seconds make the article look like 1970 and the glasses drop it (v1).
     */
    fun article(msgId: Int, index: Int, total: Int, title: String, source: String, content: String, reportTimeMs: Long): ByteArray {
        require(index in 0 until total) { "slot $index outside 0 until $total" }
        return send(
            msgId,
            AppSendNewsData(
                sessionStatus = SESSION_FILLING,
                sessionTotalCount = total,
                sessionNewsIndex = index,
                newsId = index,
                title = title.take(TITLE_MAX),
                reportTime = reportTimeMs,
                source = source.take(SOURCE_MAX),
                content = content.take(CONTENT_MAX),
            ),
        )
    }

    /** The empty send: no articles left to show. */
    fun empty(msgId: Int): ByteArray = send(msgId, AppSendNewsData(sessionStatus = SESSION_EMPTY))

    /** `newsStatus` of a cmd 10 reply: true when stored (0), false otherwise, null when the reply has no f12. */
    fun stored(reply: DashboardDataPackage): Boolean? = reply.ResNewsData?.let { it.newsStatus == 0 }

    private fun send(msgId: Int, data: AppSendNewsData): ByteArray =
        DashboardDataPackage(commandId = eDashboardCommandId.APP_SEND_NEWS_DATA, magicRandom = msgId, SendNewsData = data).encode()
}
