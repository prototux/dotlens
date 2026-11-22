package net.prototux.nothingeven.core.data.config

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ServersConfigTest {
    @Test
    fun aSchema2SearchEndpointStillMeansSearxng() {
        val text = "schema_version = 2\n[search]\nbase_url = \"https://searx.lan\"\nmodel = \"\"\n"
        val search = assertIs<ConfigDecode.Ok>(ConfigToml.decode(text)).config.search
        assertEquals(SearchConfig(provider = "searxng", baseUrl = "https://searx.lan"), search)
    }

    @Test
    fun searchTerminalAndTheStocksProxyRoundTrip() {
        val c = AppConfig(
            search = SearchConfig(provider = "openserp", openserpUrl = "http://serp.lan:7000", openserpEngine = "duckduckgo"),
            terminal = TerminalConfig(url = "http://192.168.1.20:3456", defaultProvider = "codex", name = "Work Mac"),
            stocks = StocksConfig(symbols = listOf("AAPL"), provider = "proxy", proxyUrl = "http://stocks.lan:8765"),
        )
        assertEquals(ConfigDecode.Ok(c), ConfigToml.decode(ConfigToml.encode(c)))
        assertEquals(emptyList(), c.problems())
    }

    @Test
    fun aPairingTokenInTheTerminalUrlAndUnknownChoicesAreProblems() {
        val c = AppConfig(
            search = SearchConfig(provider = "google"),
            terminal = TerminalConfig(url = "http://192.168.1.20:3456?token=abc", defaultProvider = "gpt"),
            stocks = StocksConfig(provider = "proxy", proxyUrl = "stocks.lan"),
        )
        val keys = c.problems().map { it.substringBefore(':') }
        assertTrue("search.provider" in keys)
        assertTrue("terminal.url" in keys)
        assertTrue("terminal.default_provider" in keys)
        assertTrue("stocks.proxy_url" in keys)
        assertTrue(c.problems().none { "abc" in it }, "the token is never repeated in a message")
    }
}
