package net.prototux.nothingeven.core.sim.conversate

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.conversate.ConversatePort
import net.prototux.nothingeven.core.device.conversate.ConversateRequest
import net.prototux.nothingeven.core.device.conversate.ConversateSetup
import net.prototux.nothingeven.core.device.conversate.CueCard
import net.prototux.nothingeven.core.device.conversate.CueKind
import net.prototux.nothingeven.core.device.conversate.PrepNote
import net.prototux.nothingeven.core.device.conversate.PrepNoteItem
import net.prototux.nothingeven.core.sim.evenai.EvenAiRig
import net.prototux.nothingeven.core.sim.evenai.EvenAiRig.Companion.STEP
import net.prototux.nothingeven.core.sim.evenai.EvenAiRig.Companion.connected
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** The :device:g2 Conversate port against the sim's hand-decoded screen: picker, session, cards, dwell, the end. */
@OptIn(ExperimentalCoroutinesApi::class)
class ConversateOnSimTest {
    // Not `port`: EvenAiRig already has one (the Even AI port), and a member wins over an extension.
    private val EvenAiRig.cvPort: ConversatePort get() = assertNotNull(driver.port(ConversatePort))
    private val EvenAiRig.cv: ConversateSim get() = glasses.conversate

    /** What the glasses ask next, after [act]. */
    private suspend fun TestScope.next(r: EvenAiRig, act: suspend () -> Boolean): ConversateRequest {
        val got = async { r.cvPort.requests.first() }
        runCurrent()
        assertTrue(act(), "nothing sent")
        return withTimeout(STEP) { got.await() }
    }

    private suspend fun TestScope.running(r: EvenAiRig, setup: ConversateSetup = ConversateSetup(cueDuration = 5.seconds)) {
        assertEquals(PortResult.Ok, r.cvPort.start(setup, null))
        assertEquals(ConversateScreen.Running, r.cv.view.value.screen)
    }

    @Test
    fun aMenuStartPicksANoteAndTheSessionShowsCaptionsAndACardThatReportsItsDwell() = runTest {
        val r = connected()
        assertEquals(ConversateRequest.PrepNotesWanted, next(r) { r.cv.openFromMenu() })
        assertEquals(PortResult.Ok, r.cvPort.prepNotes(listOf(PrepNoteItem(1, "Vendor call")), ConversateSetup()))
        assertEquals(ConversateScreen.Picker, r.cv.view.value.screen)
        assertEquals(listOf(1 to "Vendor call"), r.cv.view.value.notes)
        assertEquals(ConversateRequest.NoteSelected(1), next(r) { r.cv.selectNote(1) })

        val note = "Ask who presents the plan. ".repeat(40)
        assertEquals(PortResult.Ok, r.cvPort.start(ConversateSetup(cueDuration = 5.seconds), PrepNote("Vendor call", note)))
        var v = r.cv.view.value
        assertEquals(ConversateScreen.Running, v.screen)
        assertEquals("Vendor call" to note.length, v.noteTitle to v.noteText.length)
        assertEquals(5, v.settings?.cueDurationS)

        r.cvPort.caption("so who", final = false)
        r.cvPort.caption("so who presents?", final = true)
        v = r.cv.view.value
        assertEquals(listOf("so who presents?"), v.lines)
        assertEquals("", v.caption)

        val viewed = next(r) { r.cvPort.cue(CueCard(1, CueKind.Question, "Presenter", "Marek presents.")) == PortResult.Ok }
        assertEquals(ConversateRequest.CueViewed(1, 5.seconds, ConversateService.OPEN_AUTO, ConversateService.CLOSE_TIMEOUT), viewed)
        assertEquals(2, r.cv.view.value.cues.single().type, "2.3.2 QUESTION until the glasses show 2.4.1")

        // The port's heartbeat keeps the session up past the firmware's 60 s idle close.
        delay(90.seconds)
        v = r.cv.view.value
        assertEquals(ConversateScreen.Running, v.screen)
        assertEquals(0, v.firmwareCloses)
        assertTrue(v.heartbeats >= 15, "heartbeats ${v.heartbeats}")
        assertEquals(emptyList(), v.problems)
    }

    @Test
    fun theWearerClosingACardEarlyIsReportedAndANewCardReplacesTheOld() = runTest {
        val r = connected()
        running(r)
        r.cvPort.cue(CueCard(1, CueKind.Knowledge, "CXL", "Shared memory."))
        delay(2.seconds)
        val first = assertIs<ConversateRequest.CueViewed>(next(r) { r.cv.dismissCue() })
        assertEquals(Triple(1, ConversateService.OPEN_AUTO, ConversateService.CLOSE_WEARER), Triple(first.id, first.openType, first.closeType))
        // Shown from the moment the glasses got it: the 2 s plus the reply's flight back to the phone.
        assertTrue(first.shown in 2.seconds..3.seconds, "${first.shown}")
        r.cvPort.cue(CueCard(2, CueKind.People, "Marek", "Presents the plan."))
        delay(1.seconds)
        val replaced = assertIs<ConversateRequest.CueViewed>(next(r) { r.cvPort.cue(CueCard(3, CueKind.Knowledge, "Q3", "Rollout.")) == PortResult.Ok })
        assertEquals(2 to ConversateService.CLOSE_REPLACED, replaced.id to replaced.closeType)
        assertTrue(replaced.shown in 1.seconds..2.seconds, "${replaced.shown}")
        assertEquals(3, r.cv.view.value.cue?.tagId)
    }

    @Test
    fun theWearerEndingTheSessionTeachesThe241NumbersAndClosingStopsTheHeartbeat() = runTest {
        val r = connected()
        running(r)
        assertEquals(ConversateRequest.EndRequested, next(r) { r.cv.endSession() })
        r.cvPort.cue(CueCard(1, CueKind.Question, "Who", "Marek"))
        assertEquals(13, r.cv.view.value.cues.single().type, "2.4.1 TAG_TYPE_QUESTION")
        assertEquals(ConversateRequest.Closed, next(r) { r.cv.close() })
        assertEquals(ConversateScreen.Closed, r.cv.view.value.screen)
        val beats = r.cv.view.value.heartbeats
        delay(30.seconds)
        assertEquals(beats, r.cv.view.value.heartbeats)
    }

    @Test
    fun switchesAreAnsweredAndTrafficOutsideASessionIsAProblem() = runTest {
        val r = connected()
        r.cvPort.caption("too early", final = true)
        assertEquals(listOf("TRANSCRIBE_DATA while Closed"), r.cv.view.value.problems)
        running(r)
        assertEquals(ConversateRequest.SwitchInterface(captions = false, cues = true), next(r) { r.cv.switchInterface(captions = false, cues = true) })
        r.cvPort.interfaceSwitched(captions = false, cues = true, accepted = true)
        assertEquals(listOf(Triple(0, false, true)), r.cv.view.value.interfaceAnswers)
        assertEquals(ConversateRequest.SwitchLanguage("de"), next(r) { r.cv.switchLanguage("de") })
        r.cvPort.languageSwitched(accepted = false)
        assertEquals(listOf(1), r.cv.view.value.languageAnswers)
    }
}
