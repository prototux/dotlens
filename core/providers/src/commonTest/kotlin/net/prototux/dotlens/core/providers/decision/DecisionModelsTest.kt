package net.prototux.nothingeven.core.providers.decision

import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.prototux.nothingeven.core.providers.BuildResult
import net.prototux.nothingeven.core.providers.MockHttp
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.failed
import net.prototux.nothingeven.core.providers.ok
import net.prototux.nothingeven.core.providers.respondJson
import net.prototux.nothingeven.core.providers.respondText
import net.prototux.nothingeven.core.providers.settings.SettingValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DecisionModelsTest {
    private val window = CueWindow("so who presents it?", "we planned the demo. so who presents it?", listOf("Demo")).toState()

    private fun laya(http: MockHttp, key: String? = null): DecisionModel {
        val raw = buildMap {
            put("base_url", SettingValue.Text("http://127.0.0.1:8000/v1/systemone"))
            key?.let { put("api_key", SettingValue.Text(it)) }
        }
        return assertIs<BuildResult.Built<DecisionModel>>(LayaFactory.build(raw, http)).provider
    }

    private fun body(http: MockHttp, i: Int = 0): JsonObject =
        Json.parseToJsonElement((http.requests[i].body as TextContent).text).jsonObject

    @Test
    fun theRulesAnswerWhatTheyCanJudge() = runTest {
        val rules = RulesDecisionModel()
        val q = rules.decide(window, CueQuestions.all).ok().value
        assertEquals(Answer.Choice(CueQuestions.QUESTION), q[CueQuestions.CUE_KIND])
        assertEquals(Answer.Score(CueQuestions.ANSWER_SOON), q[CueQuestions.URGENCY])
        assertFalse(CueQuestions.TOPIC_REPEAT in q, "the rules cannot tell a repeat")
        val none = rules.answers("yes ok")
        assertEquals(Answer.Choice(CueQuestions.NONE), none[CueQuestions.CUE_KIND])
        assertFalse((none.getValue(CueQuestions.WORTH_A_CUE) as Answer.Noul).yes)
        assertEquals(setOf(CueQuestions.CUE_KIND), rules.answers("x", setOf(CueQuestions.CUE_KIND)).keys)
    }

    @Test
    fun layaGetsTheSystemOneShapeAndItsGateFieldsAreRead() = runTest {
        val http = MockHttp {
            respondJson(
                """{"answers": {
                  "cue_kind": {"choice": "question", "probabilities": {"question": 0.91}, "confidence": 0.99, "answer_confidence": 0.42, "route": "auto"},
                  "worth_a_cue": {"noul": 0.87, "route": "auto", "answer_confidence": 0.9},
                  "urgency": {"score": 2.2, "route": "review"},
                  "topic_repeat": {"probabilities": {"yes": 0.2, "no": 0.8}},
                  "question_is_rhetorical": {"choice": "no", "abstain": true},
                  "fact_check_candidate": {"choice": "maybe"}
                }, "usage": {"input_tokens": 120, "output_tokens": 0}}""",
            )
        }
        val a = laya(http, key = "s3cret").decide(window, CueQuestions.all).ok().value
        val request = http.requests.single()
        assertEquals(HttpMethod.Post, request.method)
        assertEquals("http://127.0.0.1:8000/v1/systemone", request.url.toString())
        assertEquals("Bearer s3cret", request.headers[HttpHeaders.Authorization])
        val sent = body(http)
        assertEquals("so who presents it?", sent["state"]!!.jsonObject["segment"]!!.jsonPrimitive.content)
        val questions = sent["questions"]!!.jsonObject
        assertEquals(CueQuestions.all.keys, questions.keys)
        assertEquals("choice", questions["cue_kind"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals(5, questions["cue_kind"]!!.jsonObject["criteria"]!!.jsonObject.size)
        assertEquals(3, questions["urgency"]!!.jsonObject["criteria"]!!.jsonArray.size)
        assertFalse("model" in sent, "an empty model is left out")

        val kind = a.getValue(CueQuestions.CUE_KIND)
        assertEquals(Answer.Choice("question", AnswerMeta(0.42, "auto")), kind)
        assertFalse(kind.meta.trusted(0.6), "a low answer_confidence is not trusted, whatever the plain confidence says")
        assertTrue(a.getValue(CueQuestions.WORTH_A_CUE).meta.trusted(0.6))
        assertEquals(Answer.Score(2, AnswerMeta(route = "review")), a[CueQuestions.URGENCY])
        assertFalse(a.getValue(CueQuestions.URGENCY).meta.trusted(0.0), "routed for review")
        assertEquals(0.2, (a.getValue(CueQuestions.TOPIC_REPEAT) as Answer.Noul).probability)
        assertFalse(a.getValue(CueQuestions.RHETORICAL).meta.trusted(0.0), "abstained")
        assertFalse(CueQuestions.FACT_CHECK in a, "an unreadable answer is left out")
    }

    @Test
    fun layaBatchesAreCappedAndKeepTheirOrder() = runTest {
        val http = MockHttp { req ->
            val n = Json.parseToJsonElement((req.body as TextContent).text).jsonObject["states"]!!.jsonArray.size
            respondJson("""{"results": [${(1..n).joinToString(",") { """{"answers": {"cue_kind": {"choice": "none"}}}""" }}], "total_usage": {}}""")
        }
        val states = List(70) { CueWindow("segment $it", "").toState() }
        val r = laya(http).decideBatch(states, mapOf(CueQuestions.CUE_KIND to CueQuestions.all.getValue(CueQuestions.CUE_KIND))).ok().value
        assertEquals(70, r.size)
        assertEquals(listOf(64, 6), (0..1).map { body(http, it)["states"]!!.jsonArray.size })
        assertEquals("http://127.0.0.1:8000/v1/systemone/batch", http.requests.first().url.toString())
    }

    @Test
    fun serverFailuresAreReturnedNotThrown() = runTest {
        val down = laya(MockHttp { respondText("model not loaded", HttpStatusCode.ServiceUnavailable) }).decide(window, CueQuestions.all).failed()
        assertEquals(ProviderError.Http(503, "model not loaded"), down)
        val junk = laya(MockHttp { respondJson("""{"detail": "ok"}""") }).decide(window, CueQuestions.all).failed()
        assertIs<ProviderError.BadResponse>(junk)
        val short = laya(MockHttp { respondJson("""{"results": []}""") }).decideBatch(listOf(window), CueQuestions.all).failed()
        assertIs<ProviderError.BadResponse>(short)
    }

    @Test
    fun jevNeedsAKeyAndTalksToTypeSafeWithItsModel() = runTest {
        assertIs<BuildResult.Invalid>(JevFactory.build(emptyMap(), MockHttp { respondJson("{}") }))
        val http = MockHttp { respondJson("""{"model": "jev-latest", "answers": {"worth_a_cue": {"type": "noul", "value": 0.7}}}""") }
        val jev = assertIs<BuildResult.Built<DecisionModel>>(JevFactory.build(mapOf("api_key" to SettingValue.Text("k")), http)).provider
        val a = jev.decide(window, CueQuestions.all).ok().value
        assertEquals(0.7, (a.getValue(CueQuestions.WORTH_A_CUE) as Answer.Noul).probability)
        assertEquals("https://api.typesafe.ai/v1/systemone", http.requests.single().url.toString())
        assertEquals("jev-latest", body(http)["model"]!!.jsonPrimitive.content)
        assertEquals(listOf("provider:decision/jev"), http.callers)
        assertFalse(JevFactory.evenCloud)
    }

    @Test
    fun aPastedEndpointIsCutBackToTheServerRoot() {
        assertEquals("http://h:8000", SystemOneClient.root("http://h:8000/v1/systemone/batch/"))
        assertEquals("http://h:8000", SystemOneClient.root("http://h:8000/v1"))
        assertEquals("https://h", SystemOneClient.root(" https://h/ "))
        assertTrue("key=set" in SystemOneServer("http://h", "secret", null, kotlin.time.Duration.ZERO).toString())
        assertFalse("secret" in SystemOneServer("http://h", "secret", null, kotlin.time.Duration.ZERO).toString())
    }
}
