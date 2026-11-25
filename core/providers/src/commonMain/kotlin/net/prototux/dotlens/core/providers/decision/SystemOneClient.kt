package net.prototux.nothingeven.core.providers.decision

import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.json.JsonObject
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.http.guarded
import net.prototux.nothingeven.core.providers.http.httpError
import net.prototux.nothingeven.core.providers.http.parseJson
import net.prototux.nothingeven.core.providers.http.redact
import kotlin.time.Duration

/** One System One server: [baseUrl] is its root (`http://host:8000`); [apiKey] goes out as a Bearer token. */
data class SystemOneServer(val baseUrl: String, val apiKey: String?, val model: String?, val timeout: Duration) {
    val target: String get() = redact(baseUrl)

    override fun toString(): String = "SystemOneServer($target, model=$model, key=${if (apiKey == null) "none" else "set"})"
}

/** POSTs `/v1/systemone` and `/v1/systemone/batch` (the batch capped at [BATCH_MAX] states per call). */
internal class SystemOneClient(private val server: SystemOneServer, private val http: HttpClient) {
    suspend fun decide(state: JsonObject, questions: Map<String, Question>): ProviderResult<Map<String, Answer>> =
        post(PATH, SystemOneJson.request(server.model, state, questions)) { body ->
            SystemOneJson.answers(body, questions)
        }

    suspend fun decideBatch(states: List<JsonObject>, questions: Map<String, Question>): ProviderResult<List<Map<String, Answer>>> {
        val out = mutableListOf<Map<String, Answer>>()
        for (chunk in states.chunked(BATCH_MAX)) {
            val r = post("$PATH/batch", SystemOneJson.batchRequest(server.model, chunk, questions)) { body ->
                SystemOneJson.batchAnswers(body, questions, chunk.size)
            }
            when (r) {
                is ProviderResult.Failed -> return r
                is ProviderResult.Ok -> out += r.value
            }
        }
        return ProviderResult.Ok(out)
    }

    private suspend fun <T> post(path: String, request: JsonObject, read: (kotlinx.serialization.json.JsonElement) -> T?): ProviderResult<T> =
        guarded(server.target) {
            val response = http.post(root(server.baseUrl) + path) {
                server.apiKey?.let { header(HttpHeaders.Authorization, "Bearer $it") }
                timeout { requestTimeoutMillis = server.timeout.inWholeMilliseconds }
                contentType(ContentType.Application.Json)
                setBody(request.toString())
            }
            if (!response.status.isSuccess()) return@guarded response.httpError()
            read(parseJson(response.bodyAsText()))?.let { ProviderResult.Ok(it) }
                ?: ProviderResult.Failed(ProviderError.BadResponse("${server.target}: no answers in the reply"))
        }

    companion object {
        const val PATH = "/v1/systemone"

        /** Laya caps a batch at 64 states (`README.md:957-1015`). */
        const val BATCH_MAX = 64

        private val TAILS = listOf("/v1/systemone/batch", "/v1/systemone", "/v1")

        /** The server root of what the user pasted: the bare host, `…/v1` or the full endpoint. */
        fun root(base: String): String {
            var b = base.trim().trimEnd('/')
            TAILS.firstOrNull { b.endsWith(it) }?.let { b = b.removeSuffix(it) }
            return b
        }
    }
}
