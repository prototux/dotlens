package net.prototux.nothingeven.core.features.conversate

import net.prototux.nothingeven.core.device.conversate.CueKind
import net.prototux.nothingeven.core.features.conversate.engine.CueEngine
import net.prototux.nothingeven.core.features.conversate.engine.DwellFeedback
import net.prototux.nothingeven.core.features.conversate.engine.EngineConfig
import net.prototux.nothingeven.core.features.conversate.engine.Verdict
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * The decision engine offline: gates, triggers, budgets, staleness. The first eleven tests are ported from evenapp
 * v1 `python/tests/test_conversate_engine.py`, same inputs and expectations.
 */
class CueEngineTest {
    private val t = 1000.seconds

    /** v1 `eng()`: no interval, no refractory, effectively no rate limit. */
    private fun eng(cfg: EngineConfig = EngineConfig(), dwell: DwellFeedback = DwellFeedback(), preempt: Boolean = false) =
        CueEngine(cfg.copy(minInterval = Duration.ZERO, refractory = Duration.ZERO, maxCuesPerMin = 100.0), dwell, preempt)

    private val Int.s: Duration get() = t + seconds

    @Test
    fun numberMakesItAKnowledgeCue() {
        val d = eng().feed("we are planning the Q3 rollout for the Berlin plant in 2026", t)
        assertTrue(d.caption.isNotEmpty())
        assertEquals(CueKind.Knowledge, d.ask?.kind)
    }

    @Test
    fun secondSimilarLineIsNotAskedTwice() {
        val e = eng()
        val d = e.feed("the audit talked about vendor risk in the supply chain and the compliance team", t)
        val ask = assertNotNull(d.ask)
        e.accept(ask.kind, "vendor risk", "the audit found three vendors at risk", t)
        val d2 = e.feed("the audit talked about vendor risk again last week and the compliance people", 1.s)
        assertNull(d2.ask)
        assertTrue("new conversation" in d2.skip, d2.skip)
    }

    @Test
    fun questionBeatsEverything() {
        assertEquals(CueKind.Question, eng().feed("how much did the funding round close at?", t).ask?.kind)
    }

    @Test
    fun rateLimitAndRefractory() {
        val e = CueEngine(EngineConfig(minInterval = Duration.ZERO, refractory = 10.seconds, maxCuesPerMin = 1.0))
        val d = e.feed("the contract mentions a force majeure clause and an indemnity of two million", t)
        assertNotNull(d.ask)
        e.accept(CueKind.Knowledge, "force majeure", "clause excusing unforeseeable events", t)
        val d2 = e.feed("and the indemnity of two million euro is capped per calendar year as well", 1.s)
        assertNull(d2.ask)
        assertTrue("rate limit" in d2.skip, d2.skip)
    }

    @Test
    fun inFlightBlocksASecondRequest() {
        val e = eng()
        assertNotNull(e.feed("let us talk about the acquisition of Nordic Semiconductor last year", t).ask)
        val d2 = e.feed("they paid four point two billion in cash and stock", 1.s)
        assertNull(d2.ask)
        assertTrue("already running" in d2.skip, d2.skip)
    }

    @Test
    fun disabledEngineOnlyTranscribes() {
        val d = eng(EngineConfig(enabled = false)).feed("a long sentence that would normally be worth a cue about something", t)
        assertEquals("a long sentence that would normally be worth a cue about something", d.caption)
        assertNull(d.ask)
        assertTrue("disabled" in d.skip)
    }

    @Test
    fun silenceAfterAQuestionAsksWhatToSay() {
        val e = eng()
        val ask = assertNotNull(e.feed("so which one of you is going to present it?", t).ask)
        assertEquals(CueKind.Question, ask.kind)
        e.accept(ask.kind, "presentation", "you are presenting it", t)
        assertEquals(CueKind.Suggest, e.onSilence(3.seconds, 3.s)?.kind)
    }

    @Test
    fun silenceInTheMiddleOfTalkingDoesNothing() {
        val e = eng()
        val ask = assertNotNull(e.feed("the reason we moved the deadline is that the supplier was late again", t).ask)
        e.accept(ask.kind, "deadline", "the supplier slipped", t)
        assertNull(e.onSilence(3.seconds, 3.s))
    }

    @Test
    fun staleAnswerIsDropped() {
        val e = eng(EngineConfig(stalenessWords = 10))
        val ask = assertNotNull(e.feed("what did the audit say about the vendor risk?", t).ask)
        for (i in 0 until 4) e.feed("people keep talking and the subject has clearly moved on $i", (1 + i).s)
        assertTrue(e.stale(ask))
    }

    @Test
    fun failuresMakeItBackOff() {
        val e = eng()
        assertNotNull(e.feed("the committee asked about the carbon offset price per tonne in 2031", t).ask)
        e.reject(1.s)
        e.reject(2.s)
        val d2 = e.feed("and they also asked about the water usage per unit produced", 3.s)
        assertNull(d2.ask)
        assertTrue("back" in d2.skip, d2.skip)
    }

    @Test
    fun statsAreReported() {
        val e = eng()
        e.feed("the panel discussed the new CXL memory pooling work", t)
        val s = e.stats()
        assertEquals(1, s.segments)
        assertTrue(s.words >= 8)
    }

    // NothingEven additions -------------------------------------------------------------------------------------

    @Test
    fun aStaleDropIsNotAModelFailure() {
        val e = eng()
        repeat(3) { i ->
            assertNotNull(e.feed("what did the audit say about the vendor risk number $i?", (i * 100).s).ask)
            e.dropStale()
        }
        assertEquals(3, e.stats().staleDrops)
        assertEquals(0, e.stats().failures)
        assertNotNull(e.feed("and what was the budget for the 2027 rollout?", 400.s).ask, "no back-off after stale drops")
    }

    @Test
    fun aKindTheWearerKeepsClosingAtOnceIsMuted() {
        val dwell = DwellFeedback()
        val e = eng(dwell = dwell)
        repeat(3) { i -> dwell.record(CueKind.People, 400.milliseconds, (i * 10).s) }
        val d = e.feed("we met with Marta Kowalski from Siemens yesterday", 40.s)
        assertNull(d.ask)
        assertTrue("closes people cards" in d.skip, d.skip)
        // Other kinds still come through.
        assertEquals(CueKind.Question, e.feed("so when is the next meeting with them?", 41.s).ask?.kind)
    }

    @Test
    fun anUrgentVerdictMayInterruptTheCardOnScreen() {
        val e = CueEngine(EngineConfig(minInterval = Duration.ZERO, refractory = 10.seconds, maxCuesPerMin = 100.0), DwellFeedback(), allowPreempt = true)
        val first = assertNotNull(e.feed("how much did the funding round close at?", t).ask)
        e.accept(first.kind, "funding round", "it closed at 40 million", t)
        val pad = " and then we went through the whole plan for the next quarter in detail with everybody present"
        val heard = e.hear("wait, what is the deadline for the filing?$pad", 2.s)
        val window = assertNotNull(heard.window)
        assertTrue(window.preemptOnly)
        val calm = Verdict(CueKind.Question, "q", decidedBy = "laya")
        assertNull(e.decided(window, calm, 2.s).ask, "a calm verdict waits for the card to go")
        val again = assertNotNull(e.hear("so what is the deadline for the filing then?$pad", 3.s).window)
        assertNotNull(e.decided(again, calm.copy(urgent = true), 3.s).ask)
    }

    @Test
    fun theRulesNeverPreempt() {
        val e = CueEngine(EngineConfig(minInterval = Duration.ZERO, refractory = 10.seconds, maxCuesPerMin = 100.0))
        val first = assertNotNull(e.feed("how much did the funding round close at?", t).ask)
        e.accept(first.kind, "funding", "40 million", t)
        val d = e.feed("wait, what is the deadline for the filing? and then we went through the whole plan for the quarter", 2.s)
        assertNull(d.ask)
        assertTrue("still on screen" in d.skip, d.skip)
    }

    @Test
    fun anAbandonedWindowFreesTheSlot() {
        val e = eng()
        val w = assertNotNull(e.hear("how much did the funding round close at?", t).window)
        assertFalse(e.hear("and who led it?", 1.s).window != null)
        e.abandon(w)
        assertNotNull(e.hear("so who led the round in the end?", 2.s).window)
    }
}
