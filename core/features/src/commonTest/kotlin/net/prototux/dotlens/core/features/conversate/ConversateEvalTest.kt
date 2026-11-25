package net.prototux.nothingeven.core.features.conversate

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import net.prototux.nothingeven.core.features.conversate.engine.EngineConfig
import net.prototux.nothingeven.core.features.conversate.eval.ConversateEval
import net.prototux.nothingeven.core.features.conversate.eval.EvalTranscript
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.decision.Answer
import net.prototux.nothingeven.core.providers.decision.CueQuestions
import net.prototux.nothingeven.core.providers.decision.DecisionModel
import net.prototux.nothingeven.core.providers.decision.Question
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class ConversateEvalTest {
    /** v1 docs/CONVERSATE.md §5.8's trace, labelled. */
    private val trace = """
        {"name": "trace", "answer_latency_s": 0.5,
         "segments": [
           {"at": 12.9, "text": "so which one of you is going to present it?", "label": "question"},
           {"at": 16.2, "text": "I think Marek volunteered last time"},
           {"at": 31.0, "text": "and the deck is in the shared drive"},
           {"at": 44.7, "text": "did the audit mention the vendor risk in EU?", "label": "question"},
           {"at": 45.0, "text": "because last year they flagged three of our suppliers for late delivery and missing paperwork"},
           {"at": 45.1, "text": "and the board wants a full report on that before the next quarterly review starts"}
         ],
         "pauses": [{"at": 19.5, "silence": 3.1}]}
    """.trimIndent()

    @Test
    fun theRulesReplayTheV1TraceAndDropTheLateAnswer() = runTest {
        val t = EvalTranscript.parse(trace)
        val r = ConversateEval.run(t, config = EngineConfig())
        assertEquals("rules", r.model)
        assertEquals(1, r.cards.size, r.cards.toString())
        assertTrue(r.cards.single().correct)
        assertEquals(1, r.staleDrops, "the second question's answer came after 30 words")
        assertEquals(1.0, r.precision)
        assertEquals(0.5, r.recall)
        assertTrue(r.cardsPerMinute > 1.0)
        assertTrue("stale drops 1" in r.toText(), r.toText())
        assertTrue("\"precision\":1.0" in r.toJson(), r.toJson())
    }

    @Test
    fun aModelIsAskedOnceForEveryWindowInABatch() = runTest {
        val model = object : DecisionModel {
            override val id = "laya"
            var batches = 0

            override suspend fun decide(state: JsonObject, questions: Map<String, Question>) =
                ProviderResult.Ok(mapOf<String, Answer>(CueQuestions.CUE_KIND to Answer.Choice(CueQuestions.NONE)))

            override suspend fun decideBatch(states: List<JsonObject>, questions: Map<String, Question>): ProviderResult<List<Map<String, Answer>>> {
                batches++
                // Laya sees everything as "nothing worth a cue".
                return ProviderResult.Ok(states.map { mapOf(CueQuestions.CUE_KIND to Answer.Choice(CueQuestions.NONE)) })
            }
        }
        val r = ConversateEval.run(EvalTranscript.parse(trace), model)
        assertEquals(1, model.batches)
        assertEquals("laya", r.model)
        assertEquals(0, r.cards.count { it.kind == "question" })
    }

    @Test
    fun aFailingModelIsReportedAndTheRulesStandIn() = runTest {
        val model = object : DecisionModel {
            override val id = "laya"
            override suspend fun decide(state: JsonObject, questions: Map<String, Question>) =
                ProviderResult.Failed(ProviderError.Network("laya.lan: ConnectException"))
        }
        val r = ConversateEval.run(EvalTranscript.parse(trace), model)
        assertTrue(r.modelFailure!!.contains("ConnectException"))
        assertEquals(1, r.cards.size)
        assertEquals("rules", r.cards.single().decidedBy)
    }

    @Test
    fun aBrokenTranscriptSaysWhatIsWrong() {
        assertTrue("label" in assertFailsWith<IllegalArgumentException> {
            EvalTranscript.parse("""{"segments": [{"at": 1, "text": "x", "label": "maybe"}]}""")
        }.message.orEmpty())
        assertTrue("time order" in assertFailsWith<IllegalArgumentException> {
            EvalTranscript.parse("""{"segments": [{"at": 2, "text": "x"}, {"at": 1, "text": "y"}]}""")
        }.message.orEmpty())
        assertFailsWith<IllegalArgumentException> { EvalTranscript.parse("[1, 2]") }
        assertEquals(1.5.seconds, EvalTranscript.parse("""{"segments": []}""").answerLatency)
    }
}
