package net.prototux.nothingeven.core.providers

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.providers.http.fetchText
import net.prototux.nothingeven.core.providers.http.redact
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class FetchTest {
    @Test
    fun errorMessagesKeepOnlySchemeAndHost() {
        assertEquals("https://cloud.example", redact("https://cloud.example/remote.php/dav/public-calendars/T0KEN?export"))
        assertEquals("https://host:8443", redact("https://user:pass@host:8443/x"))
        assertEquals("http://h", redact("http://h?appid=k"))
    }

    @Test
    fun aClientWithExpectSuccessStillReportsTheStatus() = runTest {
        val client = HttpClient(MockEngine { respondText("no", HttpStatusCode.Forbidden) }) { expectSuccess = true }
        assertEquals(403, assertIs<ProviderError.Http>(client.fetchText("https://x.example/a").failed()).status)
    }
}
