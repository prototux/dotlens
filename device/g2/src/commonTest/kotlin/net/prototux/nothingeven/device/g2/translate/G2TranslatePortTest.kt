package net.prototux.nothingeven.device.g2.translate

import g2.translate.TranslateCmd
import g2.translate.TranslateDataPackage
import g2.translate.TranslateLangSwitchRequest
import g2.translate.TranslateNotify
import g2.translate.eTranslateCommandId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.LanguagePair
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.TranslateLanguage
import net.prototux.nothingeven.core.device.TranslateRequest
import net.prototux.nothingeven.device.g2.FakeTransport
import net.prototux.nothingeven.device.g2.protocol.PbWriter
import net.prototux.nothingeven.device.g2.protocol.ServiceTable
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class G2TranslatePortTest {
    private val pair = LanguagePair("FR", "EN")
    private val languages = listOf(TranslateLanguage("AUTO", "Auto"), TranslateLanguage("FR", "French"), TranslateLanguage("EN", "English"))

    private fun TestScope.port(t: FakeTransport) = G2TranslatePort(t, 1.seconds, sleep = { delay(it) })

    private fun FakeTransport.packages() = sent.map { TranslateDataPackage.ADAPTER.decode(it.payload) }

    /** COMM_RESP `{1 errorCode}` echoing the msgId; 66 is outside the 2.4.1 enum. */
    private fun commResp(s: FakeTransport.Sent, code: Int) = FakeTransport.reply(
        TranslateMessages.SID,
        PbWriter().varint(1, eTranslateCommandId.COMM_RESP.value).varint(2, s.msgId).message(7, PbWriter().varint(1, code)).encode(),
    )

    @Test
    fun theServiceIdIsTranslate() = assertEquals("translate", ServiceTable.key(TranslateMessages.SID))

    @Test
    fun openCarriesThePickerListAndThePairKeys() = runTest {
        val t = FakeTransport()
        assertEquals(PortResult.Ok, port(t).open(pair, languages))
        val ctrl = t.packages().single().ctrl!!
        assertEquals(TranslateCmd.OPEN, ctrl.cmd)
        assertEquals("FR>EN", ctrl.languagePair.utf8())
        assertEquals("FR", ctrl.srcKey.utf8())
        assertEquals("EN", ctrl.dstKey.utf8())
        assertEquals(listOf("AUTO" to "Auto", "FR" to "French", "EN" to "English"), ctrl.langList.map { it.key.utf8() to it.text.utf8() })
        assertEquals(TranslateMessages.USE_GLASSES_MIC, ctrl.useAudio)
    }

    @Test
    fun aDuplicateMagicIsRetriedWithAFreshOneAfterASecond() = runTest {
        var refusals = 2
        val t = FakeTransport { s -> if (refusals-- > 0) commResp(s, TranslateMessages.MAGIC_DUPLICATE) else commResp(s, 0) }
        val start = testScheduler.currentTime
        assertEquals(PortResult.Ok, port(t).open(pair, languages))
        assertEquals(3, t.sent.size)
        assertEquals(3, t.sent.map { it.msgId }.toSet().size)
        assertEquals(2_000, testScheduler.currentTime - start)
    }

    @Test
    fun retriesStopAfterFiveAndOtherErrorsAreNotRetried() = runTest {
        val always = FakeTransport { commResp(it, TranslateMessages.MAGIC_DUPLICATE) }
        assertEquals(PortResult.Rejected(66, "translate: error code 66"), port(always).open(pair, languages))
        assertEquals(1 + G2TranslatePort.OPEN_RETRIES, always.sent.size)

        val failing = FakeTransport { commResp(it, 1) }
        assertIs<PortResult.Rejected>(port(failing).open(pair, languages))
        assertEquals(1, failing.sent.size)
    }

    @Test
    fun resultsNeedAnOpenSessionAndAreCutToTheLimit() = runTest {
        val t = FakeTransport()
        val p = port(t)
        assertIs<PortResult.Rejected>(p.result("bonjour", "hello", final = true))
        p.open(pair, languages)
        assertEquals(PortResult.Ok, p.result("é".repeat(400), "…", final = false))
        val r = t.packages().last().result!!
        assertEquals(TranslateMessages.MAX_TEXT_BYTES, r.srcText.size)
        assertEquals(0, r.endFlag)
        p.result("bonjour", "hello", final = true)
        assertEquals(1, t.packages().last().result!!.endFlag)
    }

    @Test
    fun heartbeatsRunOnlyWhileOpen() = runTest {
        val t = FakeTransport()
        val p = port(t)
        backgroundScope.launch { p.run() }
        p.open(pair, languages)
        delay(9.seconds)
        val beats = t.packages().count { it.commandId == eTranslateCommandId.TRANSLATE_HEARTBEAT }
        assertEquals(2, beats)
        p.close()
        assertEquals(TranslateCmd.CLOSE, t.packages().last().ctrl!!.cmd)
        delay(10.seconds)
        assertEquals(beats, t.packages().count { it.commandId == eTranslateCommandId.TRANSLATE_HEARTBEAT })
    }

    @Test
    fun glassesNotifiesBecomeRequestsAndALanguagePickIsAnsweredFirst() = runTest {
        val t = FakeTransport()
        val p = port(t)
        backgroundScope.launch { p.run() }
        val got = async { p.requests.take(3).toList() }
        runCurrent()
        p.onInbound(Lens.Left, true, notify(TranslateCmd.OPEN))
        p.onInbound(Lens.Right, true, notify(TranslateCmd.OPEN))
        p.onInbound(
            Lens.Right, true,
            TranslateDataPackage(
                commandId = eTranslateCommandId.TRANSLATE_OS_REQUEST_LANG_SWITCH,
                langSwitchReq = TranslateLangSwitchRequest(langKey = "DE".encodeUtf8()),
            ),
        )
        p.onInbound(Lens.Right, true, notify(TranslateCmd.CLOSE))
        assertEquals(listOf(TranslateRequest.Opened, TranslateRequest.LanguagePicked("DE"), TranslateRequest.Closed), got.await())
        assertEquals(listOf(eTranslateCommandId.TRANSLATE_APP_RESPONSE_LANG_SWITCH), t.packages().map { it.commandId })
    }

    @Test
    fun theGlassesClosingEndsTheSession() = runTest {
        val t = FakeTransport()
        val p = port(t)
        backgroundScope.launch { p.run() }
        p.open(pair, languages)
        val closed = async { p.requests.first() }
        runCurrent()
        p.onInbound(Lens.Right, true, notify(TranslateCmd.CLOSE))
        closed.await()
        assertIs<PortResult.Rejected>(p.result("a", "b", final = true))
        assertEquals(PortResult.Ok, p.close())
        assertEquals(1, t.sent.size)
    }

    private fun notify(cmd: TranslateCmd) = TranslateDataPackage(commandId = eTranslateCommandId.TRANSLATE_NOTIFY, notify = TranslateNotify(cmd = cmd))
}
