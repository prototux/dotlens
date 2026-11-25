package net.prototux.nothingeven.core.providers

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory

/**
 * An [HttpFactory] over a Ktor MockEngine; records who asked for a client and every request. Each client applies
 * the caller's [configure] block (plugins such as HttpTimeout), like the real factory; all share the engine.
 */
class MockHttp(handler: MockRequestHandler) : HttpFactory {
    private val engine = MockEngine(handler)
    val callers = mutableListOf<String>()
    val requests: List<HttpRequestData> get() = engine.requestHistory

    override fun client(feature: FeatureId, configure: HttpClientConfig<*>.() -> Unit): HttpClient {
        callers += feature.value
        return HttpClient(engine) { configure() }
    }

    fun client(caller: String): HttpClient = client(FeatureId(caller))
}

fun MockRequestHandleScope.respondJson(body: String, status: HttpStatusCode = HttpStatusCode.OK): HttpResponseData =
    respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))

fun MockRequestHandleScope.respondText(body: String, status: HttpStatusCode = HttpStatusCode.OK): HttpResponseData =
    respond(body, status, headersOf(HttpHeaders.ContentType, "text/plain"))

fun <T> ProviderResult<T>.ok(): ProviderResult.Ok<T> =
    this as? ProviderResult.Ok<T> ?: throw AssertionError("expected Ok, got $this")

fun ProviderResult<*>.failed(): ProviderError =
    (this as? ProviderResult.Failed)?.error ?: throw AssertionError("expected Failed, got $this")
