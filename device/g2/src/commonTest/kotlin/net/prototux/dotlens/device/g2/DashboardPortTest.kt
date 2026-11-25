package net.prototux.nothingeven.device.g2

import g2.dashboard.AppSendNewsData
import g2.dashboard.DashboardDataPackage
import g2.dashboard.DeviceResponseNewData
import g2.dashboard.DeviceResponseNewsInfo
import g2.dashboard.eDashboardCommandId
import g2.dashboard.rStockWidget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.DashboardWidget
import net.prototux.nothingeven.core.device.Headline
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.StockQuote
import net.prototux.nothingeven.core.link.FramePurpose
import net.prototux.nothingeven.device.g2.link.StepOutcome
import net.prototux.nothingeven.device.g2.ports.G2DashboardPort
import net.prototux.nothingeven.device.g2.protocol.DashboardMessages
import net.prototux.nothingeven.device.g2.protocol.NewsMessages
import net.prototux.nothingeven.device.g2.protocol.ServiceTable
import net.prototux.nothingeven.device.g2.protocol.StockData
import net.prototux.nothingeven.device.g2.transport.ReplyKey

class DashboardPortTest {
    private val now = Instant.fromEpochSeconds(1_700_000_000)
    private val clock = object : Clock {
        override fun now() = this@DashboardPortTest.now
    }
    private val timeout = 1.seconds

    private fun port(t: FakeTransport) = G2DashboardPort(t, clock, { 0.hours }, timeout)

    private fun decode(s: FakeTransport.Sent) = DashboardDataPackage.ADAPTER.decode(s.payload)

    private fun stock(s: FakeTransport.Sent): rStockWidget = decode(s).dashboardReceive!!.bashboardConfig!!.widgetComponents!!.stock!!

    private fun article(s: FakeTransport.Sent): AppSendNewsData = decode(s).SendNewsData!!

    private fun FakeTransport.commands() = sent.map { it.command }

    /** Glasses that offer [slots] news slots ([slots] null: a plain ack) and store every article. */
    private fun newsGlasses(vararg slots: Int?, status: (Int) -> Int = { 0 }): FakeTransport {
        val counts = slots.toMutableList()
        var articles = 0
        return FakeTransport { s ->
            when (s.command) {
                CMD_SLOTS -> counts.removeAt(0)?.let { n -> reply(s, slotsReply(s, n)) } ?: FakeTransport.ack(s)
                CMD_ARTICLE -> reply(s, storedReply(s, status(articles++)))
                else -> FakeTransport.ack(s)
            }
        }
    }

    private fun reply(s: FakeTransport.Sent, body: DashboardDataPackage) = FakeTransport.reply(ServiceTable.DASHBOARD, body.encode())

    private fun slotsReply(s: FakeTransport.Sent, n: Int) = DashboardDataPackage(
        commandId = eDashboardCommandId.DEV_RESPONSE_NEWS_INFO,
        magicRandom = s.msgId,
        ResNewsInfo = DeviceResponseNewsInfo(totalNewsCount = n),
    )

    private fun storedReply(s: FakeTransport.Sent, status: Int) = DashboardDataPackage(
        commandId = eDashboardCommandId.DEV_RESPONSE_NEWS_DATA,
        magicRandom = s.msgId,
        ResNewsData = DeviceResponseNewData(newsStatus = status),
    )

    private val headlines = List(6) { Headline("Title $it", "Source", if (it == 0) null else "Body $it") }

    // --- stocks ------------------------------------------------------------------------------------

    @Test
    fun stocksArePagedFloatPricesWithAReferenceLine() = runTest {
        val t = FakeTransport()
        val quotes = listOf(StockQuote("AAPL", 203.0, 1.5), StockQuote("MSFT", 410.0, -0.5))
        assertEquals(PortResult.Ok, port(t).push(listOf(DashboardWidget.Stocks(quotes))))
        val slots = t.sent.map(::stock)
        assertEquals(listOf(2, 2), slots.map { it.stockTotal })
        assertEquals(listOf(0, 1), slots.map { it.stockNum })
        assertEquals(listOf(203f, 410f), slots.map { it.stock!!.currentPrice })
        assertEquals(listOf(DashboardMessages.TREND_UP, DashboardMessages.TREND_DOWN), slots.map { it.stock!!.changingTrend })
        assertEquals(200f, slots[0].stock!!.darkPrice, "previous close from the change")
    }

    @Test
    fun noQuotesClearsTheStockWidget() = runTest {
        val t = FakeTransport()
        assertEquals(PortResult.Ok, port(t).push(listOf(DashboardWidget.Stocks(emptyList()))))
        val clear = stock(t.sent.single())
        assertEquals(0, clear.stockTotal)
        assertEquals(null, clear.stock)
    }

    @Test
    fun chartKeepsTheNewestPointsTheFirmwareTakes() {
        val data = StockData("AAPL", 1f, 0f, intraday = List(200) { it.toFloat() })
        val s = DashboardDataPackage.ADAPTER.decode(DashboardMessages.stock(1, 0, 1, data))
            .dashboardReceive!!.bashboardConfig!!.widgetComponents!!.stock!!.stock!!
        assertEquals(DashboardMessages.MAX_CHART_POINTS, s.pointTotal)
        assertEquals(DashboardMessages.MAX_CHART_POINTS, s.brightPrice.size)
        assertEquals(15f, s.brightPrice.first())
        assertEquals(199f, s.brightPrice.last())
    }

    // --- news --------------------------------------------------------------------------------------

    @Test
    fun newsAsksForSlotsThenFillsThemInMilliseconds() = runTest {
        val t = newsGlasses(3)
        assertEquals(PortResult.Ok, port(t).push(listOf(DashboardWidget.News(headlines))))
        assertEquals(listOf(CMD_SLOTS, CMD_ARTICLE, CMD_ARTICLE, CMD_ARTICLE), t.commands())
        val articles = t.sent.drop(1).map(::article)
        assertEquals(listOf(3, 3, 3), articles.map { it.sessionTotalCount })
        assertEquals(listOf(0, 1, 2), articles.map { it.sessionNewsIndex })
        assertEquals(listOf(0, 1, 2), articles.map { it.newsId })
        assertEquals(now.toEpochMilliseconds(), articles[0].reportTime)
        assertEquals("Title 0", articles[0].content, "no body: the title is the content")
        assertEquals("Body 1", articles[1].content)
        assertTrue(t.sent.all { it.request.lens == Lens.Right && it.request.reply == ReplyKey.MsgId })
    }

    @Test
    fun newsAssumesFiveSlotsWhenTheCountDoesNotComeBack() = runTest {
        val t = newsGlasses(null)
        assertEquals(PortResult.Ok, port(t).push(listOf(DashboardWidget.News(headlines))))
        assertEquals(NewsMessages.DEFAULT_SLOTS, t.sent.count { it.command == CMD_ARTICLE })
    }

    @Test
    fun anArticleNotStoredIsSentOnceMore() = runTest {
        val t = newsGlasses(1, status = { n -> if (n == 0) 1 else 0 })
        assertEquals(PortResult.Ok, port(t).push(listOf(DashboardWidget.News(headlines))))
        assertEquals(listOf(CMD_SLOTS, CMD_ARTICLE, CMD_ARTICLE), t.commands())
    }

    @Test
    fun anArticleNeverStoredFailsThePush() = runTest {
        val t = newsGlasses(1, status = { 1 })
        val result = port(t).push(listOf(DashboardWidget.News(headlines)))
        assertEquals(PortResult.Rejected(null, "news slot 0 not stored after 2 sends"), result)
    }

    @Test
    fun zeroStoredNewsStillSendsTheDefaultBatchAndClearsNothing() = runTest {
        // Hardware test 1 (fw 2.4.0.24): every cmd 8 said 0 (totalNewsCount absent), even after a clear-all, and the
        // old reading ("no slots") ended every push with "the glasses offer no news slots" (I114).
        val t = newsGlasses(0)
        val port = port(t)
        assertEquals(PortResult.Ok, port.push(listOf(DashboardWidget.Weather(20.0, "sunny"), DashboardWidget.News(headlines))))
        assertEquals(listOf(CMD_RECEIVE, CMD_SLOTS) + List(NewsMessages.DEFAULT_SLOTS) { CMD_ARTICLE }, t.commands())
        val articles = t.sent.filter { it.command == CMD_ARTICLE }.map(::article)
        assertTrue(articles.all { it.sessionTotalCount == NewsMessages.DEFAULT_SLOTS })
    }

    @Test
    fun fewerHeadlinesThanSlotsSayHowManyCome() = runTest {
        val t = newsGlasses(5)
        assertEquals(PortResult.Ok, port(t).push(listOf(DashboardWidget.News(headlines.take(2)))))
        assertEquals(listOf(2, 2), t.sent.filter { it.command == CMD_ARTICLE }.map(::article).map { it.sessionTotalCount })
    }

    @Test
    fun emptyNewsSendsTheEmptySession() = runTest {
        val t = newsGlasses()
        assertEquals(PortResult.Ok, port(t).push(listOf(DashboardWidget.News(emptyList()))))
        val empty = article(t.sent.single())
        assertEquals(NewsMessages.SESSION_EMPTY, empty.sessionStatus)
        assertEquals(0, empty.sessionTotalCount)
    }

    @Test
    fun aGlassesNewsRequestRepushesTheLastHeadlines() = runTest {
        val t = newsGlasses(2, 2)
        val port = port(t)
        port.push(listOf(DashboardWidget.News(headlines)))
        t.sent.clear()
        backgroundScope.launch { port.serveGlassesRequests() }
        port.onNewsWanted()
        runCurrent()
        assertEquals(listOf(CMD_SLOTS, CMD_ARTICLE, CMD_ARTICLE), t.commands())
    }

    // --- clear-all and revive ----------------------------------------------------------------------

    @Test
    fun clearAllForgetsWhatWasShown() = runTest {
        val t = FakeTransport()
        val port = port(t)
        port.push(listOf(DashboardWidget.Stocks(listOf(StockQuote("AAPL", 1.0, 0.0)))))
        assertEquals(PortResult.Ok, port.clearAll())
        assertEquals(CMD_CLEAR_ALL, t.sent.last().command)
        assertEquals(StepOutcome.Skipped("nothing pushed yet"), port.reviveDashboard(Lens.Right))
    }

    @Test
    fun theClearAllResponseEndsTheWait() = runTest {
        val port = port(FakeTransport())
        val cleared = async { port.clearAll() }
        runCurrent()
        port.onClearAllDone()
        runCurrent()
        assertTrue(cleared.isCompleted)
        assertTrue(testScheduler.currentTime < G2DashboardPort.CLEAR_ALL_WAIT.inWholeMilliseconds)
    }

    @Test
    fun reviveRepushesEveryWidgetAsInitFrames() = runTest {
        val t = newsGlasses(1, 1)
        val port = port(t)
        val widgets = listOf(DashboardWidget.News(headlines), DashboardWidget.Weather(20.0, "fog"))
        assertEquals(PortResult.Ok, port.push(widgets))
        t.sent.clear()
        assertEquals(StepOutcome.Skipped("dashboard is driven on the right lens"), port.reviveDashboard(Lens.Left))
        assertEquals(StepOutcome.Passed, port.reviveDashboard(Lens.Right))
        assertEquals(listOf(CMD_RECEIVE, CMD_SLOTS, CMD_ARTICLE), t.commands())
        assertTrue(t.sent.all { it.request.purpose == FramePurpose.Init })
    }

    private companion object {
        const val CMD_RECEIVE = 2
        const val CMD_SLOTS = 7
        const val CMD_ARTICLE = 9
        const val CMD_CLEAR_ALL = 13
    }
}
