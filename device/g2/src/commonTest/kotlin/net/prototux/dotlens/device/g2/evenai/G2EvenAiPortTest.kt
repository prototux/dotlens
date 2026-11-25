package net.prototux.nothingeven.device.g2.evenai

import g2.common.eErrorCode
import g2.even_ai.EvenAIControl
import g2.even_ai.EvenAIDataPackage
import g2.even_ai.EvenAIEvent
import g2.even_ai.EvenAISuggestionConfirmInfo
import g2.even_ai.EvenAITriggerInfo
import g2.even_ai.eEvenAICommandId
import g2.even_ai.eEvenAIEvent
import g2.even_ai.eEvenAIStatus
import g2.even_ai.eEvenAITriggerSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.CardValue
import net.prototux.nothingeven.core.device.EvenAiAbilities
import net.prototux.nothingeven.core.device.EvenAiConfig
import net.prototux.nothingeven.core.device.EvenAiRequest
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.SkillCard
import net.prototux.nothingeven.core.device.TurnId
import net.prototux.nothingeven.core.device.TurnRef
import net.prototux.nothingeven.device.g2.FakeTransport
import net.prototux.nothingeven.device.g2.protocol.PbWriter
import net.prototux.nothingeven.device.g2.protocol.ServiceTable
import net.prototux.nothingeven.device.g2.transport.G2Reply
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class G2EvenAiPortTest {
    private val ref = TurnRef(TurnId(5), 11)
    private val askRef = TurnRef(TurnId(5), 10)

    private fun TestScope.port(t: FakeTransport) = G2EvenAiPort(
        t, 1.seconds, now = { Instant.fromEpochMilliseconds(testScheduler.currentTime) }, sleep = { delay(it) },
    )

    private fun FakeTransport.packages() = sent.map { EvenAIDataPackage.ADAPTER.decode(it.payload) }

    /** COMM_RSP {errorCode} echoing the msgId. */
    private fun commRsp(s: FakeTransport.Sent, code: eErrorCode) = FakeTransport.reply(
        ServiceTable.EVEN_AI,
        PbWriter().varint(1, eEvenAICommandId.COMM_RSP.value).varint(2, s.msgId).message(12, PbWriter().varint(1, code.value)).encode(),
    )

    @Test
    fun aReplyBeforeAnyAskGetsThePlaceholderAsk() = runTest {
        val t = FakeTransport()
        val p = port(t)
        assertEquals(PortResult.Ok, p.open())
        assertEquals(PortResult.Ok, p.reply(ref, "Hi.", final = true))
        assertEquals(
            listOf(eEvenAICommandId.CTRL, eEvenAICommandId.ASK, eEvenAICommandId.REPLY),
            t.packages().map { it.commandId },
        )
        assertEquals(" ", t.packages()[1].askInfo!!.text.utf8())
        assertEquals(eEvenAIStatus.EVEN_AI_ENTER, t.packages()[0].ctrl!!.status)
    }

    @Test
    fun aLongAnswerGoesOutInPacedPacketsUnderTheLimit() = runTest {
        val t = FakeTransport()
        val p = port(t)
        p.open()
        p.ask(askRef, "Tell me a story")
        val story = (1..60).joinToString(" ") { "Line $it of the story." }
        val sentAt = mutableListOf<Long>()
        t.respond = { sentAt += testScheduler.currentTime; FakeTransport.ack(it) }
        assertEquals(PortResult.Ok, p.reply(ref, story, final = true))
        val replies = t.packages().filter { it.commandId == eEvenAICommandId.REPLY }.map { it.replyInfo!! }
        assertTrue(replies.size > 2)
        assertTrue(replies.all { it.text.size <= ReplyChunks.MAX_BYTES })
        assertEquals(story, replies.joinToString("") { it.text.utf8() })
        assertEquals(1, replies.last().fTextEnd)
        assertTrue(replies.dropLast(1).all { it.fTextEnd == 0 })
        assertTrue(sentAt.zipWithNext { a, b -> b - a }.all { it >= ReplyChunks.INTERVAL.inWholeMilliseconds })
    }

    @Test
    fun streamedPiecesFasterThanTheIntervalAreHeldAndSentTogether() = runTest {
        val t = FakeTransport()
        val p = port(t)
        p.open()
        p.ask(askRef, "Count")
        p.reply(ref, "One, ", final = false)
        p.reply(ref, "two, ", final = false)
        delay(200.milliseconds)
        p.reply(ref, "three.", final = false)
        p.reply(ref, "", final = true)
        val texts = t.packages().filter { it.commandId == eEvenAICommandId.REPLY }.map { it.replyInfo!!.text.utf8() }
        assertEquals(listOf("One, ", "two, three.", ""), texts)
    }

    @Test
    fun legacyGlassesGet232ShapesAndNoCards() = runTest {
        val t = FakeTransport { s ->
            if (EvenAIDataPackage.ADAPTER.decode(s.payload).commandId == eEvenAICommandId.HOME) commRsp(s, eErrorCode.NOT_SUPPORT) else FakeTransport.ack(s)
        }
        val p = port(t)
        assertEquals(PortResult.Unsupported, p.home("Hi", emptyList()))
        assertEquals(EvenAiAbilities.Basic, p.abilities.value)
        // Known 2.3.2: no second probe.
        assertEquals(PortResult.Unsupported, p.home("Hi", emptyList()))
        assertEquals(1, t.packages().count { it.commandId == eEvenAICommandId.HOME })
        p.open()
        p.ask(askRef, "Hello")
        p.ask(askRef, "Hello there")
        val asks = t.packages().filter { it.commandId == eEvenAICommandId.ASK }
        assertEquals(listOf("Hello", "Hello there"), asks.map { it.askInfo!!.text.utf8() })
        assertTrue(asks.all { it.sessionId == 0 && it.askInfo!!.turnId == 0L && it.askInfo!!.replaceFrom == 0 })
        assertEquals(PortResult.Unsupported, p.skill(ref, SkillCard.Value(1, "Brightness 50%", CardValue.Brightness(50))))
        p.configure(EvenAiConfig(wakeWord = true, autoExit = 30.seconds))
        assertEquals(0, t.packages().last().config!!.autoExitTimeoutS)
    }

    @Test
    fun editsOfAQuestionPastTheLimitPointIntoWhatWasSent() = runTest {
        val t = FakeTransport()
        val p = port(t)
        p.home("Good morning", emptyList())
        p.open()
        val long = "a".repeat(ReplyChunks.MAX_BYTES + 40)
        p.ask(askRef, long)
        p.ask(askRef, long + " more")
        p.ask(askRef, "a".repeat(ReplyChunks.MAX_BYTES - 10) + "b")
        val asks = t.packages().filter { it.commandId == eEvenAICommandId.ASK }.map { it.askInfo!! }
        assertEquals(ReplyChunks.MAX_BYTES, asks.first().text.size)
        assertEquals(2, asks.size, "growing past the limit changes nothing on the glasses")
        assertEquals(ReplyChunks.MAX_BYTES - 10 to "b", asks[1].replaceFrom to asks[1].text.utf8())
    }

    @Test
    fun anEchoedHomeMeans241IdsAndQuestionEdits() = runTest {
        val t = FakeTransport()
        val p = port(t)
        assertEquals(PortResult.Ok, p.home("Good morning", emptyList()))
        assertEquals(EvenAiAbilities.Full, p.abilities.value)
        p.open()
        p.ask(askRef, "Hello")
        p.ask(askRef, "Hello there")
        val asks = t.packages().filter { it.commandId == eEvenAICommandId.ASK }
        assertEquals(listOf(0 to "Hello", 5 to " there"), asks.map { it.askInfo!!.replaceFrom to it.askInfo!!.text.utf8() })
        assertTrue(asks.all { it.sessionId != 0 && it.askInfo!!.turnId == 5L && it.askInfo!!.id == 10L })
        p.configure(EvenAiConfig(wakeWord = true, autoExit = 30.seconds))
        assertEquals(30, t.packages().last().config!!.autoExitTimeoutS)
    }

    @Test
    fun heartbeatsRunWhileThePopupIsOpenOnly() = runTest {
        val t = FakeTransport()
        val p = port(t)
        backgroundScope.launch { p.run() }
        p.open()
        delay(10.seconds)
        val beats = t.packages().count { it.commandId == eEvenAICommandId.HEARTBEAT }
        assertEquals(3, beats)
        p.exit()
        delay(10.seconds)
        assertEquals(beats, t.packages().count { it.commandId == eEvenAICommandId.HEARTBEAT })
    }

    @Test
    fun aLostLinkStopsTheHeartbeat() = runTest {
        val t = FakeTransport()
        val p = port(t)
        backgroundScope.launch { p.run() }
        p.open()
        t.respond = { G2Reply.Failed(PortResult.NotConnected) }
        delay(10.seconds)
        assertEquals(1, t.packages().count { it.commandId == eEvenAICommandId.HEARTBEAT })
    }

    @Test
    fun glassesNotifiesBecomeRequestsAndTeachTheSchema() = runTest {
        val p = port(FakeTransport())
        backgroundScope.launch { p.run() }
        val confirm = async { p.requests.first() }
        runCurrent()
        val event = EvenAIEvent(event = eEvenAIEvent.SUGGESTION_CONFIRM, suggestionConfirmInfo = EvenAISuggestionConfirmInfo(suggestionId = 2))
        val pkg = EvenAIDataPackage(commandId = eEvenAICommandId.EVENT, event = event)
        p.onInbound(Lens.Left, notify = true, pkg)
        p.onInbound(Lens.Right, notify = false, pkg)
        p.onInbound(Lens.Right, notify = true, pkg)
        assertEquals(EvenAiRequest.SuggestionConfirm(2), confirm.await())
        assertEquals(EvenAiAbilities.Full, p.abilities.value)

        val closed = async { p.requests.first() }
        runCurrent()
        p.onInbound(Lens.Right, true, EvenAIDataPackage(commandId = eEvenAICommandId.CTRL, ctrl = EvenAIControl(status = eEvenAIStatus.EVEN_AI_EXIT)))
        assertIs<EvenAiRequest.Closed>(closed.await())
    }

    @Test
    fun aWakeUpWithTriggerInfoIs241() = runTest {
        val p = port(FakeTransport())
        backgroundScope.launch { p.run() }
        val wake = EvenAIControl(status = eEvenAIStatus.EVEN_AI_WAKE_UP, triggerInfo = EvenAITriggerInfo(source = eEvenAITriggerSource.TRIGGER_SOURCE_VOICE))
        p.onInbound(Lens.Right, true, EvenAIDataPackage(commandId = eEvenAICommandId.CTRL, ctrl = wake))
        runCurrent()
        assertEquals(EvenAiAbilities.Full, p.abilities.value)
    }

    @Test
    fun aCommRspWithAnErrorIsARefusal() = runTest {
        val t = FakeTransport { commRsp(it, eErrorCode.FAIL) }
        val r = port(t).open()
        assertIs<PortResult.Rejected>(r)
        assertEquals(eErrorCode.FAIL.value, r.code)
    }
}
