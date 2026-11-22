package net.prototux.nothingeven.core.sim.evenai

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import net.prototux.nothingeven.core.device.AiTrigger
import net.prototux.nothingeven.core.device.CardApp
import net.prototux.nothingeven.core.device.CardOption
import net.prototux.nothingeven.core.device.CardValue
import net.prototux.nothingeven.core.device.EvenAiAbilities
import net.prototux.nothingeven.core.device.EvenAiConfig
import net.prototux.nothingeven.core.device.EvenAiRequest
import net.prototux.nothingeven.core.device.HistoryDirection
import net.prototux.nothingeven.core.device.HistoryItem
import net.prototux.nothingeven.core.device.HistoryPage
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.SkillCard
import net.prototux.nothingeven.core.device.Suggestion
import net.prototux.nothingeven.core.device.TurnId
import net.prototux.nothingeven.core.device.TurnRef
import net.prototux.nothingeven.core.sim.evenai.EvenAiRig.Companion.STEP
import net.prototux.nothingeven.core.sim.evenai.EvenAiRig.Companion.connected
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** The :device:g2 Even AI port against the sim's hand-decoded firmware model: shapes, pacing, cards, history. */
@OptIn(ExperimentalCoroutinesApi::class)
class EvenAiOnSimTest {
    private val ask = TurnRef(TurnId(2), 4)
    private val answer = TurnRef(TurnId(2), 5)

    @Test
    fun aLongStreamedAnswerKeepsTheFirmwareLimitsAndThePopupStaysOpen() = runTest {
        val r = connected()
        val wake = async { r.driver.events.filterIsInstance<AiTrigger>().first() }
        runCurrent()
        r.ai.wake()
        assertEquals(AiTrigger.Kind.LongPress, withTimeout(STEP) { wake.await() }.kind)
        assertEquals(PortResult.Ok, r.port.open())
        r.port.ask(ask, "Tell me")
        r.port.ask(ask, "Tell me a story")
        r.port.thinking()
        val story = (1..80).joinToString(" ") { "Sentence $it of a long story." }
        story.chunked(37).forEach { r.port.reply(answer, it, final = false) }
        assertEquals(PortResult.Ok, r.port.reply(answer, "", final = true))
        // Longer than the 10 s heartbeat deadline: the port's heartbeat keeps the popup up.
        delay(25.seconds)
        val v = r.ai.view.value
        assertEquals(PopupState.Open, v.state)
        assertEquals("Tell me a story", v.question)
        assertEquals(story, v.answer)
        assertTrue(v.answerDone)
        assertTrue(v.largestReply <= ReplyLimits.MAX_BYTES)
        assertTrue((v.shortestReplyGapMs ?: Long.MAX_VALUE) >= ReplyLimits.MIN_GAP.inWholeMilliseconds, "gap ${v.shortestReplyGapMs}")
        assertEquals(emptyList(), v.problems)
        assertTrue(v.heartbeats >= 7)
        assertEquals(listOf(2L, 2L), v.turnIds)

        assertEquals(PortResult.Ok, r.port.exit())
        assertEquals(PopupState.Closed, r.ai.view.value.state)
    }

    @Test
    fun aWakeUpLeftUnansweredIsClosedByTheFirmware() = runTest {
        val r = connected()
        val closed = async { r.port.requests.first() }
        runCurrent()
        r.ai.wake()
        assertIs<EvenAiRequest.Closed>(withTimeout(STEP) { closed.await() })
        assertEquals(1, r.ai.view.value.firmwareExits)
    }

    @Test
    fun a232FirmwareGets232ShapesAndTextInsteadOfCards() = runTest {
        val r = connected(EvenAiSchema.V232)
        assertEquals(PortResult.Unsupported, r.port.home("Hello", listOf(Suggestion(1, "What's new?"))))
        assertEquals(EvenAiAbilities.Basic, r.port.abilities.value)
        r.port.open()
        r.port.ask(ask, "Open the teleprompter")
        assertEquals(PortResult.Unsupported, r.port.skill(answer, SkillCard.Value(1, "50%", CardValue.Brightness(50))))
        assertEquals(PortResult.Ok, r.port.skill(answer, SkillCard.Launch(2, CardApp.Teleprompt, "Teleprompt")))
        val card = r.ai.view.value.card!!
        assertEquals("skill" to 4, card.kind to card.skillId)
        assertEquals(0, r.ai.view.value.sessionId)
        assertEquals(emptyList(), r.ai.view.value.problems)
    }

    @Test
    fun the241HomeCardsAndAnswersRoundTrip() = runTest {
        val r = connected()
        assertEquals(PortResult.Ok, r.port.home("Good morning", listOf(Suggestion(1, "What's on my calendar today?"))))
        assertEquals(EvenAiAbilities.Full, r.port.abilities.value)
        assertEquals("Good morning", r.ai.view.value.home!!.greeting)
        r.port.configure(EvenAiConfig(wakeWord = true, autoExit = 20.seconds))
        assertEquals(SimAiConfig(wakeWord = true, streamSpeed = 32, autoExitS = 20), r.ai.view.value.config)

        val picked = async { r.port.requests.first() }
        runCurrent()
        r.ai.pickSuggestion(1)
        assertEquals(EvenAiRequest.SuggestionConfirm(1), withTimeout(STEP) { picked.await() })

        r.port.open()
        assertTrue(r.ai.view.value.sessionId != 0)
        r.port.ask(ask, "Delete it")
        r.port.skill(answer, SkillCard.Choice(7, "Delete the note?", "", listOf(CardOption(1, "Yes"), CardOption(2, "No"))))
        val card = r.ai.view.value.card!!
        assertEquals("action" to 7, card.kind to card.instance)
        assertEquals(listOf(1 to "Yes", 2 to "No"), card.options)
        val confirmed = async { r.port.requests.first() }
        runCurrent()
        r.ai.confirmCard(1)
        assertEquals(EvenAiRequest.SkillConfirm(7, listOf(1)), withTimeout(STEP) { confirmed.await() })
    }

    @Test
    fun theFirmwareAutoExitsAfterTheAnswer() = runTest {
        val r = connected()
        r.port.home("Hi", emptyList())
        r.port.configure(EvenAiConfig(wakeWord = true, autoExit = 8.seconds))
        r.port.open()
        r.port.ask(ask, "Hi")
        r.port.reply(answer, "Hello.", final = true)
        val closed = async { r.port.requests.filterIsInstance<EvenAiRequest.Closed>().first() }
        runCurrent()
        delay(10.seconds)
        assertIs<EvenAiRequest.Closed>(closed.await())
        assertEquals(PopupState.Closed, r.ai.view.value.state)
    }

    @Test
    fun historyPagesGoBackAsItemsAndAnEnd() = runTest {
        val r = connected()
        r.port.home("Hi", emptyList())
        val asked = async { r.port.requests.first() }
        runCurrent()
        r.ai.requestHistory(requestId = 3, direction = EvenAiSim.LATEST, anchor = 0, max = 5)
        val query = assertIs<EvenAiRequest.History>(withTimeout(STEP) { asked.await() }).query
        assertEquals(HistoryDirection.Latest to 5, query.direction to query.max)
        val at = r.clock.now()
        val topic = HistoryItem.Topic(1, 1L shl 40, "What time is it?", at, at, 2, "today")
        assertEquals(PortResult.Ok, r.port.history(query, HistoryPage(listOf(topic), hasOlder = false, hasNewer = false)))
        val page = r.ai.view.value.history.single()
        assertEquals(3, page.requestId)
        assertTrue(page.ended)
        assertEquals("What time is it?", (page.items.single() as SimHistoryItem.Topic).title)

        r.port.topic(topic.copy(title = "Renamed"))
        assertEquals("Renamed", r.ai.view.value.topics.getValue(1).title)
    }
}
