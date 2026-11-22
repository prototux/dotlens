package net.prototux.nothingeven.device.g2.teleprompt

import g2.teleprompt.TelepromptCommandId
import g2.teleprompt.TelepromptCtrlCmd
import g2.teleprompt.TelepromptDataPackage
import g2.teleprompt.TelepromptFileListRequest
import g2.teleprompt.TelepromptFileSelect
import g2.teleprompt.TelepromptMode
import g2.teleprompt.TelepromptModeSwitchRequest
import g2.teleprompt.TelepromptPageDataRequest
import g2.teleprompt.TelepromptScrollMode
import g2.teleprompt.TelepromptScrollSync
import g2.teleprompt.TelepromptStatusNotify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.TeleprompterMode
import net.prototux.nothingeven.core.device.TeleprompterRequest
import net.prototux.nothingeven.core.device.TeleprompterScript
import net.prototux.nothingeven.core.device.TeleprompterStart
import net.prototux.nothingeven.device.g2.FakeTransport
import net.prototux.nothingeven.device.g2.protocol.PbWriter
import net.prototux.nothingeven.device.g2.protocol.ServiceTable
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class G2TeleprompterPortTest {
    /** 60 lines of "line N" = 6 pages. */
    private val script = (1..60).joinToString("\n") { "line $it" }

    private fun TestScope.port(t: FakeTransport) = G2TeleprompterPort(t, 1.seconds, sleep = { delay(it) })

    private fun FakeTransport.packages() = sent.map { TelepromptDataPackage.ADAPTER.decode(it.payload) }

    private fun start(mode: TeleprompterMode = TeleprompterMode.Manual, at: Int = 0) =
        TeleprompterStart(script, mode, wordsPerMinute = 120, countdown = 3.seconds, startAt = at)

    @Test
    fun theServiceIdIsTeleprompt() = assertEquals("teleprompt", ServiceTable.key(TelepromptMessages.SID))

    @Test
    fun startSendsThePixelWidthAndPreloadsThreePages() = runTest {
        val t = FakeTransport()
        assertEquals(PortResult.Ok, port(t).start(start(TeleprompterMode.Auto)))
        val sent = t.packages()
        val s = sent[0].ctrl!!.startSettings!!
        assertEquals(TelepromptCtrlCmd.START, sent[0].ctrl!!.cmd)
        assertEquals(TelepromptMode.MODE_AUTO, s.mode)
        assertEquals(567, s.displayWidth)
        assertEquals(9, s.displayLines)
        assertEquals(6, s.totalPages)
        assertEquals(60, s.totalLines)
        assertEquals(3, s.countdownSeconds)
        assertEquals(1_000, s.scrollIntervalMs) // 120 wpm, "line N" = 2 words a line
        assertEquals(TelepromptScrollMode.SCROLL_MODE_PAGINATION, s.scrollMode)
        assertEquals(listOf(0, 1, 2), sent.drop(1).map { it.pageData!!.pageId })
        val first = sent[1].pageData!!
        assertEquals(10, first.pageLineCount)
        assertTrue(first.pageText.utf8().startsWith("line 1\n"))
        assertTrue(first.pageText.utf8().endsWith("line 10 \n"))
    }

    @Test
    fun aStartPositionPicksThePageAndLineAndThePreloadFollowsIt() = runTest {
        val t = FakeTransport()
        val offset = script.indexOf("line 25")
        port(t).start(start(at = offset))
        val s = t.packages()[0].ctrl!!.startSettings!!
        assertEquals(2, s.startPageId)
        assertEquals(4, s.startLineId)
        assertEquals(listOf(2, 3, 4), t.packages().drop(1).map { it.pageData!!.pageId })
    }

    @Test
    fun pageRequestsAreAnsweredFromTheRunningScriptOnly() = runTest {
        val t = FakeTransport()
        val p = port(t)
        backgroundScope.launch { p.run() }
        p.onInbound(Lens.Right, true, pageRequest(0))
        runCurrent()
        assertEquals(0, t.sent.size)
        p.start(start())
        val before = t.sent.size
        p.onInbound(Lens.Right, true, pageRequest(5))
        p.onInbound(Lens.Right, true, pageRequest(6))
        p.onInbound(Lens.Right, true, TelepromptDataPackage(commandId = TelepromptCommandId.TELEPROMPT_PAGE_DATA_REQUEST))
        runCurrent()
        assertEquals(listOf(5, 0), t.packages().drop(before).map { it.pageData!!.pageId })
        assertEquals("line 51", t.packages()[before].pageData!!.pageText.utf8().lines().first())
    }

    @Test
    fun followSyncsTheLineOncePerLine() = runTest {
        val t = FakeTransport()
        val p = port(t)
        assertIs<PortResult.Rejected>(p.follow(10))
        p.start(start(TeleprompterMode.Ai))
        val before = t.sent.size
        p.follow(script.indexOf("line 13"))
        p.follow(script.indexOf("line 13") + 2)
        p.follow(script.indexOf("line 14"))
        val syncs = t.packages().drop(before).map { it.aiSync!! }
        assertEquals(listOf(1 to 2, 1 to 3), syncs.map { it.pageId to it.lineId })
    }

    @Test
    fun theGlassesMenuFlowAndScrollingBecomeRequests() = runTest {
        val t = FakeTransport()
        val p = port(t)
        backgroundScope.launch { p.run() }
        val got = async { p.requests.take(5).toList() }
        runCurrent()
        p.onInbound(Lens.Right, true, TelepromptDataPackage(commandId = TelepromptCommandId.TELEPROMPT_FILE_LIST_REQUEST, fileListReq = TelepromptFileListRequest()))
        runCurrent()
        p.list(listOf(TeleprompterScript("7", "Keynote")), TeleprompterMode.Ai)
        p.onInbound(Lens.Right, true, TelepromptDataPackage(commandId = TelepromptCommandId.TELEPROMPT_FILE_SELECT, fileSelect = TelepromptFileSelect("7".encodeUtf8())))
        runCurrent()
        p.start(start())
        p.onInbound(Lens.Right, true, TelepromptDataPackage(commandId = TelepromptCommandId.TELEPROMPT_PAGE_SCROLL_SYNC, scrollSync = TelepromptScrollSync(pageId = 1, lineId = 1)))
        p.onInbound(Lens.Right, true, TelepromptDataPackage(commandId = TelepromptCommandId.TELEPROMPT_OS_REQUEST_MODE_SWITCH, modeSwitchReq = TelepromptModeSwitchRequest(TelepromptMode.MODE_AUTO)))
        p.onInbound(Lens.Right, true, TelepromptDataPackage(commandId = TelepromptCommandId.TELEPROMPT_STATUS_NOTIFY, statusNotify = TelepromptStatusNotify(TelepromptCtrlCmd.CLOSE)))
        assertEquals(
            listOf(
                TeleprompterRequest.ListScripts,
                TeleprompterRequest.Select("7"),
                TeleprompterRequest.Scrolled(script.indexOf("line 12")),
                TeleprompterRequest.ModeSwitched(TeleprompterMode.Auto),
                TeleprompterRequest.Closed,
            ),
            got.await(),
        )
        val list = t.packages().first().fileList!!
        assertEquals(listOf("7" to "Keynote"), list.files.map { it.fileId.utf8() to it.filename.utf8() })
        assertEquals(TelepromptMode.MODE_AI, list.menuConfig!!.mode)
        assertTrue(t.packages().any { it.commandId == TelepromptCommandId.TELEPROMPT_APP_RESPONSE_MODE_SWITCH })
        // Closed by the glasses: stop sends nothing more.
        val count = t.sent.size
        assertEquals(PortResult.Ok, p.stop())
        assertEquals(count, t.sent.size)
    }

    @Test
    fun theFileListIsCutToTheFirmwareLimits() = runTest {
        val t = FakeTransport()
        port(t).list((1..30).map { TeleprompterScript("id-$it-" + "x".repeat(80), "t".repeat(200)) }, TeleprompterMode.Manual)
        val files = t.packages().single().fileList!!.files
        assertEquals(TelepromptMessages.MAX_FILES, files.size)
        assertTrue(files.all { it.fileId.size <= 64 && it.filename.size <= 128 })
    }

    @Test
    fun anEndOfSessionRequestIsConfirmedWithClose() = runTest {
        val t = FakeTransport()
        val p = port(t)
        backgroundScope.launch { p.run() }
        p.start(start())
        p.onInbound(Lens.Right, true, TelepromptDataPackage(commandId = TelepromptCommandId.TELEPROMPT_OS_REQUEST_END_SESSION))
        runCurrent()
        assertEquals(TelepromptCtrlCmd.CLOSE, t.packages().last().ctrl!!.cmd)
    }

    @Test
    fun aRefusedStartLeavesNoScriptUp() = runTest {
        val t = FakeTransport {
            FakeTransport.reply(
                TelepromptMessages.SID,
                PbWriter().varint(1, TelepromptCommandId.TELEPROMPT_COMM_RESP.value).varint(2, it.msgId).message(12, PbWriter().varint(1, 1)).encode(),
            )
        }
        val p = port(t)
        assertEquals(PortResult.Rejected(1, "teleprompt: error code 1"), p.start(start()))
        assertEquals(1, t.sent.size)
        assertIs<PortResult.Rejected>(p.follow(0))
    }

    @Test
    fun heartbeatsCarryThePositionWhileAScriptIsUp() = runTest {
        val t = FakeTransport()
        val p = port(t)
        backgroundScope.launch { p.run() }
        p.start(start(TeleprompterMode.Ai))
        p.follow(script.indexOf("line 23"))
        delay(6.seconds)
        val beat = t.packages().single { it.commandId == TelepromptCommandId.TELEPROMPT_HEART_BEAT }.heartBeat!!
        assertEquals(2 to 2, beat.appPageId to beat.appLineId)
        p.stop()
        delay(10.seconds)
        assertEquals(1, t.packages().count { it.commandId == TelepromptCommandId.TELEPROMPT_HEART_BEAT })
    }

    private fun pageRequest(page: Int) =
        TelepromptDataPackage(commandId = TelepromptCommandId.TELEPROMPT_PAGE_DATA_REQUEST, pageDataReq = TelepromptPageDataRequest(page))
}
