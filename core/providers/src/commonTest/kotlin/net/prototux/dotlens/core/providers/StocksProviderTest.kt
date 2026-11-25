package net.prototux.nothingeven.core.providers

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import net.prototux.nothingeven.core.providers.settings.SchemaResult
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.stocks.JsonQuotesConfig
import net.prototux.nothingeven.core.providers.stocks.JsonQuotesFactory
import net.prototux.nothingeven.core.providers.stocks.Quote
import net.prototux.nothingeven.core.providers.stocks.pick
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class StocksProviderTest {
    private val cfg = JsonQuotesConfig(
        urlTemplate = "https://quotes.home.example/q/{symbol}?fmt=json",
        symbols = listOf("^GSPC", "BRK.B", "DEAD"),
        pricePath = "data.0.price",
        changePath = "data.0.change_percent",
    )

    @Test
    fun eachSymbolIsFetchedEncodedAndPickedByPath() = runTest {
        val http = MockHttp { req ->
            when (req.url.encodedPath) {
                "/q/%5EGSPC" -> respondJson("""{"data":[{"price":6012.5,"change_percent":-0.42}]}""")
                "/q/BRK.B" -> respondJson("""{"data":[{"price":"512.10"}]}""")
                else -> respondJson("""{"data":[]}""")
            }
        }
        val result = JsonQuotesFactory.create(cfg, http).quotes().ok()

        assertEquals(listOf(Quote("^GSPC", 6012.5, -0.42), Quote("BRK.B", 512.10, null)), result.value)
        assertEquals(3, http.requests.size)
        assertEquals("json", http.requests.first().url.parameters["fmt"])
        assertIs<ProviderError.BadResponse>(result.problems.single())
    }

    @Test
    fun pickFollowsV1Semantics() {
        val root = Json.parseToJsonElement("""{"a":{"0":"key","list":[1,{"b":2}]}}""")
        assertEquals("\"key\"", pick(root, "a.0").toString())
        assertEquals("2", pick(root, "a.list.1.b").toString())
        assertEquals(root, pick(root, ""))
        assertNull(pick(root, "a.list.9"))
        assertNull(pick(root, "a.list.x"))
        assertNull(pick(root, "a.0.deeper"))
    }

    @Test
    fun theUrlTemplateMustCarryTheSymbol() {
        val raw = mapOf(
            "custom_url" to SettingValue.Text("https://quotes.example/q"),
            "symbols" to SettingValue.TextList(listOf("AAPL")),
        )
        assertIs<SchemaResult.Invalid>(JsonQuotesFactory.schema.resolve(raw))
        val ok = raw + ("custom_url" to SettingValue.Text("https://quotes.example/q/{symbol}"))
        val values = assertIs<SchemaResult.Valid>(JsonQuotesFactory.schema.resolve(ok)).values
        assertEquals("price", JsonQuotesFactory.config(values).pricePath)
    }
}
