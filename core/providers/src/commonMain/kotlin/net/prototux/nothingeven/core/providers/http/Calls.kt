package net.prototux.nothingeven.core.providers.http

import io.ktor.client.plugins.ResponseException
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import net.prototux.nothingeven.core.net.NetBlockedException
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderResult
import kotlin.coroutines.cancellation.CancellationException

/**
 * Runs one provider call and turns every exception into a [ProviderResult.Failed]; cancellation (including an
 * outer `withTimeout`) still propagates. [what] names the target in messages: pass a [redact]ed URL, never one
 * with a token in it.
 */
internal suspend fun <T> guarded(what: String, block: suspend () -> ProviderResult<T>): ProviderResult<T> = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: ResponseException) {
    ProviderResult.Failed(ProviderError.Http(e.response.status.value, ""))
} catch (e: SerializationException) {
    ProviderResult.Failed(ProviderError.BadResponse("$what: not JSON"))
} catch (e: Exception) {
    ProviderResult.Failed(networkError(what, e))
}

/** Engine messages may repeat the URL with a token in it, so only the exception class is kept. */
internal fun networkError(what: String, e: Throwable): ProviderError.Network {
    val blocked = generateSequence(e) { it.cause }.filterIsInstance<NetBlockedException>().firstOrNull()
    return if (blocked != null) {
        ProviderError.Network("$what: blocked by the network policy (${blocked.verdict})")
    } else {
        ProviderError.Network("$what: ${e::class.simpleName}")
    }
}

/** A non-2xx answer as an error; the start of the body says why (servers put the reason there). */
internal suspend fun HttpResponse.httpError(): ProviderResult.Failed =
    ProviderResult.Failed(ProviderError.Http(status.value, bodyAsText().take(ERROR_BODY_CHARS)))

internal fun parseJson(text: String): JsonElement = Json.parseToJsonElement(text)
