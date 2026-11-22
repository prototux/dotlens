package net.prototux.nothingeven.core.providers

import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.providers.search.OpenSerpConfig
import net.prototux.nothingeven.core.providers.search.OpenSerpFactory
import net.prototux.nothingeven.core.providers.search.SearchHit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.seconds

class OpenSerpSearchTest {
    private fun serp(http: MockHttp, engine: String = "google", language: String = "") =
        OpenSerpFactory.create(OpenSerpConfig("http://serp.lan:7000/", engine, language, 30.seconds), http)

    @Test
    fun theEngineEndpointGetsTextLimitAndLanguage() = runTest {
        val http = MockHttp {
            respondJson(
                """{"query":{"text":"x"},"meta":{"took_ms":12},"results":[""" +
                    """{"rank":1,"type":"ad","title":"Buy","url":"https://ad.example","snippet":"ad"},""" +
                    """{"rank":2,"type":"organic","title":"Rain","url":"https://a.example","snippet":" Wet. "},""" +
                    """{"rank":3,"title":"","url":"https://b.example"}]}""",
            )
        }
        val hits = serp(http, engine = "duckduckgo", language = "FR").search("pluie à Paris", 5).ok().value
        assertEquals(listOf(SearchHit("Rain", "https://a.example", "Wet."), SearchHit("https://b.example", "https://b.example", "")), hits)
        val url = http.requests.single().url
        assertEquals("/duckduckgo/search", url.encodedPath)
        assertEquals("pluie à Paris", url.parameters["text"])
        assertEquals("5", url.parameters["limit"])
        assertEquals("FR", url.parameters["lang"])
        assertEquals(listOf("provider:search/openserp"), http.callers)
    }

    @Test
    fun theOlderBareArrayWithDescriptionsIsReadToo() = runTest {
        val http = MockHttp {
            respondJson("""[{"rank":1,"url":"https://a.example","title":"A","description":"first","ad":false},{"url":"https://x.example","ad":true}]""")
        }
        assertEquals(listOf(SearchHit("A", "https://a.example", "first")), serp(http).search("a", 3).ok().value)
    }

    @Test
    fun errorsAndOddAnswersAreFailures() = runTest {
        assertIs<ProviderError.Http>(serp(MockHttp { respondJson("""{"error":"captcha"}""", HttpStatusCode.ServiceUnavailable) }).search("a", 1).failed())
        assertIs<ProviderError.BadResponse>(serp(MockHttp { respondJson("""{"meta":{}}""") }).search("a", 1).failed())
        assertEquals(emptyList(), serp(MockHttp { error("no request for a blank query") }).search(" ", 3).ok().value)
    }
}
