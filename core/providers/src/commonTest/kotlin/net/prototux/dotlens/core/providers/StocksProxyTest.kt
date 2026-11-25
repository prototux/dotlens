package net.prototux.nothingeven.core.providers

import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.providers.stocks.Intraday
import net.prototux.nothingeven.core.providers.stocks.Quote
import net.prototux.nothingeven.core.providers.stocks.StocksProxy
import net.prototux.nothingeven.core.providers.stocks.StocksProxyConfig
import net.prototux.nothingeven.core.providers.stocks.StocksProxyFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class StocksProxyTest {
    private fun proxy(http: MockHttp, vararg symbols: String) =
        StocksProxyFactory.create(StocksProxyConfig("http://stocks.lan:8765/", symbols.toList()), http) as StocksProxy

    @Test
    fun oneRequestForAllSymbolsInTheConfiguredOrder() = runTest {
        val http = MockHttp {
            respondJson(
                """{"quotes":[{"symbol":"MSFT","price":420.5,"change_percent":1.25,"source":"stooq"},""" +
                    """{"symbol":"^GSPC","price":"6012.5"}],"errors":{"NOPE":"no data from stooq or yfinance"}}""",
            )
        }
        val r = proxy(http, "^GSPC", "msft", "NOPE").quotes().ok()
        assertEquals(listOf(Quote("^GSPC", 6012.5, null), Quote("msft", 420.5, 1.25)), r.value)
        assertEquals("NOPE: no data from stooq or yfinance", r.problems.single().message)
        assertEquals("/quote/%5EGSPC,msft,NOPE", http.requests.single().url.encodedPath)
    }

    @Test
    fun noQuoteAtAllIsAFailure() = runTest {
        val http = MockHttp { respondJson("""{"quotes":[],"errors":{"X":"rate limited"}}""") }
        assertEquals("X: rate limited", proxy(http, "X").quotes().failed().message)
        assertIs<ProviderError.Http>(proxy(MockHttp { respondJson("{}", HttpStatusCode.BadGateway) }, "X").quotes().failed())
    }

    @Test
    fun intradayIsReadForTheSparkline() = runTest {
        val http = MockHttp { respondJson("""{"symbol":"AAPL","t":[1700000000,1700000300],"c":[189.1,189.4],"previous_close":188.0}""") }
        val i = proxy(http).intraday("AAPL", interval = "5m").ok().value
        assertEquals(Intraday("AAPL", listOf(1700000000, 1700000300), listOf(189.1, 189.4), 188.0), i)
        assertEquals("1d", http.requests.single().url.parameters["range"])
        assertEquals("/intraday/AAPL", http.requests.single().url.encodedPath)
        val broken = proxy(MockHttp { respondJson("""{"t":[1],"c":[]}""") }).intraday("AAPL")
        assertIs<ProviderError.BadResponse>(broken.failed())
    }
}
