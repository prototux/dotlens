package net.prototux.nothingeven.core.providers.http

import io.ktor.client.HttpClient
import io.ktor.client.plugins.ResponseException
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderResult
import kotlin.coroutines.cancellation.CancellationException

/** How much of an error body ends up in [ProviderError.Http.message]. */
internal const val ERROR_BODY_CHARS = 200

/** GET [url] as text. Every failure becomes a [ProviderResult.Failed]; cancellation still propagates. */
internal suspend fun HttpClient.fetchText(url: String): ProviderResult<String> = try {
    val response = get(url)
    val body = response.bodyAsText()
    if (response.status.isSuccess()) {
        ProviderResult.Ok(body)
    } else {
        ProviderResult.Failed(ProviderError.Http(response.status.value, body.take(ERROR_BODY_CHARS)))
    }
} catch (e: CancellationException) {
    throw e
} catch (e: ResponseException) {
    // Only thrown when the factory's client sets expectSuccess; the body is not read again here.
    ProviderResult.Failed(ProviderError.Http(e.response.status.value, ""))
} catch (e: Exception) {
    // Ktor engines throw IOException subclasses, URL parser errors and the net policy's block as exceptions.
    ProviderResult.Failed(ProviderError.Network("${redact(url)}: ${e::class.simpleName}"))
}

/**
 * Scheme and host only, for error messages: queries carry API keys (OpenWeather `appid`) and private calendar
 * links carry a token in the path. Engine exception messages may repeat the full URL, so only the exception
 * class is kept.
 */
internal fun redact(url: String): String {
    val afterScheme = url.indexOf("://").let { if (it < 0) 0 else it + 3 }
    val end = url.indexOfAny(charArrayOf('/', '?', '#'), afterScheme).let { if (it < 0) url.length else it }
    // Userinfo (`user:password@host`) is dropped too.
    return url.substring(0, afterScheme) + url.substring(afterScheme, end).substringAfterLast('@')
}

internal suspend fun HttpClient.fetchJson(url: String): ProviderResult<JsonElement> =
    when (val text = fetchText(url)) {
        is ProviderResult.Failed -> text
        is ProviderResult.Ok -> try {
            ProviderResult.Ok(Json.parseToJsonElement(text.value))
        } catch (e: SerializationException) {
            ProviderResult.Failed(ProviderError.BadResponse("${redact(url)}: not JSON"))
        }
    }
