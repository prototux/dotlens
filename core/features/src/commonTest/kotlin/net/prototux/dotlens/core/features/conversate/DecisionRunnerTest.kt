package net.prototux.nothingeven.core.features.conversate

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import net.prototux.nothingeven.core.device.conversate.CueKind
import net.prototux.nothingeven.core.features.conversate.engine.GatedWindow
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.decision.Answer
import net.prototux.nothingeven.core.providers.decision.AnswerMeta
import net.prototux.nothingeven.core.providers.decision.CueQuestions
import net.prototux.nothingeven.core.providers.decision.DecisionModel
import net.prototux.nothingeven.core.providers.decision.Question
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class DecisionRunnerTest {
    /** A decision model that answers with [answer], fails, or never answers. */
    private class FakeModel(var answer: (JsonObject) -> ProviderResult<Map<String, Answer>>?) : DecisionModel {
        override val id = "laya"
        val states = mutableListOf<JsonObject>()

        override suspend fun decide(state: JsonObject, questions: Map<String, Question>): ProviderResult<Map<String, Answer>> {
            states += state
            return answer(state) ?: awaitCancellation()
        }
    }

    private var now = Duration.ZERO
    private val question = GatedWindow("so who is going to present it?", "we planned the demo. so who is going to present it?", 5.seconds, listOf("Demo"))
    private val statement = GatedWindow("the room was booked for the afternoon", "the room was booked for the afternoon", 5.seconds, emptyList())

    private fun runner(m: DecisionModel?, budget: Int = DecisionRunner.BUDGET) =
        DecisionRunner(m, minWords = 12, deadline = 800.milliseconds, minConfidence = 0.6, now = { now }, budget = budget)

    private fun ok(vararg a: Pair<String, Answer>) = ProviderResult.Ok(mapOf(*a))

    @Test
    fun withoutAModelTheRulesDecideLikeV1() = runTest {
        val v = runner(null).verdict(question)
        assertEquals(CueKind.Question, v.kind)
        assertEquals("a question was just asked", v.reason)
        assertEquals("rules", v.decidedBy)
    }

    @Test
    fun aTrustedModelAnswerOverridesTheRulesAndSeesTheWindow() = runTest {
        val m = FakeModel {
            ok(
                CueQuestions.WORTH_A_CUE to Answer.Noul(0.9, AnswerMeta(0.92, "auto")),
                CueQuestions.CUE_KIND to Answer.Choice(CueQuestions.PEOPLE, AnswerMeta(0.8, "auto")),
                CueQuestions.URGENCY to Answer.Score(CueQuestions.ANSWER_NOW, AnswerMeta(0.9, "auto")),
            )
        }
        val v = runner(m).verdict(statement)
        assertEquals(CueKind.People, v.kind)
        assertTrue(v.urgent)
        assertEquals("laya", v.decidedBy)
        assertEquals("the room was booked for the afternoon", m.states.single()["segment"].toString().trim('"'))
    }

    @Test
    fun anUntrustedAnswerFallsBackToTheRulesForThatQuestion() = runTest {
        // A low answer_confidence and a "review" route are ignored; the plain confidence is never read.
        val m = FakeModel {
            ok(
                CueQuestions.CUE_KIND to Answer.Choice(CueQuestions.NONE, AnswerMeta(answerConfidence = 0.3)),
                CueQuestions.WORTH_A_CUE to Answer.Noul(0.1, AnswerMeta(answerConfidence = 0.95, route = "review")),
            )
        }
        assertEquals(CueKind.Question, runner(m).verdict(question).kind)
    }

    @Test
    fun aRhetoricalQuestionGetsNoCardAndAFactBecomesAFactCheck() = runTest {
        val rhetorical = FakeModel { ok(CueQuestions.RHETORICAL to Answer.Noul(0.97)) }
        assertNull(runner(rhetorical).verdict(question).kind)
        val fact = FakeModel {
            ok(
                CueQuestions.CUE_KIND to Answer.Choice(CueQuestions.KNOWLEDGE),
                CueQuestions.WORTH_A_CUE to Answer.Noul(0.9),
                CueQuestions.FACT_CHECK to Answer.Noul(0.9),
            )
        }
        assertEquals(CueKind.FactCheck, runner(fact).verdict(statement).kind)
    }

    @Test
    fun aSlowModelMissesTheDeadlineAndTheRulesDecide() = runTest {
        val r = runner(FakeModel { null })
        val v = r.verdict(question)
        assertEquals(CueKind.Question, v.kind)
        assertEquals("rules (laya slow)", v.decidedBy)
        assertEquals(1, r.fallbacks)
    }

    @Test
    fun aFailingModelIsLeftAloneForAWhile() = runTest {
        val m = FakeModel { ProviderResult.Failed(ProviderError.Network("laya.lan: ConnectException")) }
        val r = runner(m)
        assertEquals("rules (laya down)", r.verdict(question).decidedBy)
        now = 10.seconds
        assertEquals("rules (laya down)", r.verdict(question).decidedBy)
        assertEquals(1, m.states.size, "not asked again while down")
        now = 10.seconds + DecisionRunner.DOWN_FOR
        m.answer = { ok(CueQuestions.CUE_KIND to Answer.Choice(CueQuestions.QUESTION)) }
        assertEquals("laya", r.verdict(question).decidedBy)
    }

    @Test
    fun theModelIsAskedAtMostOncePerIntervalAndWithinTheSessionBudget() = runTest {
        val m = FakeModel { ok(CueQuestions.CUE_KIND to Answer.Choice(CueQuestions.QUESTION)) }
        val r = runner(m, budget = 3)
        assertEquals("laya", r.verdict(question).decidedBy)
        now = 500.milliseconds
        assertEquals("rules (laya rate)", r.verdict(question).decidedBy, "captions closer than the interval")
        assertEquals(1, m.states.size)
        for (i in 1..4) {
            now = DecisionRunner.MIN_INTERVAL * i
            r.verdict(question)
        }
        assertEquals(3, m.states.size, "the budget caps the calls")
        assertEquals(3, r.modelCalls)
        now = DecisionRunner.MIN_INTERVAL * 10
        assertEquals("rules (laya budget)", r.verdict(question).decidedBy)
    }
}
