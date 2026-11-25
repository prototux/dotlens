package net.prototux.nothingeven.ui.graph.live

import io.ktor.client.request.get
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.net.NetBlockedException
import net.prototux.nothingeven.ui.graph.EndpointTester
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.model.Endpoint
import net.prototux.nothingeven.ui.model.EndpointUrl
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * "Test connection": one GET through the app's only HTTP client, so the Even-cloud and cleartext rules apply.
 * Any HTTP answer counts as reachable; a WebSocket URL is probed over its HTTP(S) counterpart.
 */
class NetEndpointTester(private val http: HttpFactory, private val timeout: Duration = 10.seconds) : EndpointTester {
    override suspend fun test(endpoint: Endpoint): Outcome {
        EndpointUrl.problem(endpoint.url)?.let { return Outcome.Failed(it) }
        val url = endpoint.url.trim().replaceFirst(Regex("^ws", RegexOption.IGNORE_CASE), "http")
        val client = http.client(CALLER)
        return try {
            Outcome.Ok("HTTP ${withTimeout(timeout) { client.get(url) }.status.value}")
        } catch (e: TimeoutCancellationException) {
            Outcome.Failed("No answer within $timeout")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val blocked = generateSequence<Throwable>(e) { it.cause }.filterIsInstance<NetBlockedException>().firstOrNull()
            Outcome.Failed(blocked?.let { "Blocked by the network policy: ${it.verdict}" } ?: (e.message ?: e::class.simpleName ?: "error"))
        } finally {
            client.close()
        }
    }

    private companion object {
        val CALLER = FeatureId("endpoint_test")
    }
}
