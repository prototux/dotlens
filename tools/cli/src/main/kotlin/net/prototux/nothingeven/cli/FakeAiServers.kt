package net.prototux.nothingeven.cli

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.util.Collections
import kotlinx.serialization.json.JsonPrimitive
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory

/**
 * Local stand-ins for the user's OpenAI-compatible servers (Ktor MockEngine, nothing leaves the process): speech
 * to text answers [QUESTION]; the chat model first calls `g2_brightness` with [LEVEL], then, once it has the tool
 * result, streams a long answer in several SSE chunks so the glasses get more than one REPLY packet.
 */
class FakeAiServers(private val log: (String) -> Unit = {}) : HttpFactory {
    val calls: MutableList<String> = Collections.synchronizedList(mutableListOf())

    override fun client(feature: FeatureId, configure: HttpClientConfig<*>.() -> Unit): HttpClient =
        HttpClient(MockEngine { request -> answer(request) }) { configure() }

    private suspend fun MockRequestHandleScope.answer(request: HttpRequestData) = when {
        request.url.encodedPath.endsWith("/audio/transcriptions") -> {
            calls += "stt"
            respond("""{"text":"$QUESTION"}""", HttpStatusCode.OK, JSON)
        }
        request.url.encodedPath.endsWith("/chat/completions") -> {
            val body = request.body.toByteArray().decodeToString()
            val afterTool = "\"role\":\"tool\"" in body
            calls += if (afterTool) "llm(answer)" else "llm(tool call)"
            log("fake llm: ${body.length} B request, tools ${"\"tools\"" in body}")
            respond(if (afterTool) answerStream() else TOOL_CALL, HttpStatusCode.OK, SSE)
        }
        else -> respond("not found", HttpStatusCode.NotFound)
    }

    private fun answerStream(): String =
        ANSWER.chunked(ANSWER_CHUNK).joinToString("") { "data: {\"choices\":[{\"delta\":{\"content\":${JsonPrimitive(it)}}}]}\n\n" } +
            "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n"

    companion object {
        const val STT_URL = "https://stt.sim.invalid/v1"
        const val LLM_URL = "https://llm.sim.invalid/v1"
        const val QUESTION = "Set the brightness to sixty percent and tell me about the dashboard"
        const val LEVEL = 60
        private const val ANSWER_CHUNK = 90

        val ANSWER = "Done, the display is at sixty percent. " +
            "Your dashboard shows the weather, the next calendar events, a few stock quotes and the latest headlines, " +
            "all fetched by this phone from the servers you chose, never from Even's cloud. ".repeat(4) +
            "Ask me again to change anything."

        private val TOOL_CALL =
            "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_1\",\"type\":\"function\"," +
                "\"function\":{\"name\":\"g2_brightness\",\"arguments\":\"{\\\"level\\\":$LEVEL}\"}}]}}]}\n\n" +
                "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}]}\n\ndata: [DONE]\n\n"

        private val JSON = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
        private val SSE = headersOf(HttpHeaders.ContentType, ContentType.Text.EventStream.toString())
    }
}

/** No secrets: the fake servers need no key. */
object NoSecrets : SecretStore {
    override suspend fun get(key: String): String? = null
    override suspend fun put(key: String, value: String) = Unit
    override suspend fun delete(key: String) = Unit
}
