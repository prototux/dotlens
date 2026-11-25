package net.prototux.nothingeven.core.providers

import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import net.prototux.nothingeven.core.providers.http.OpenAiEndpoint
import net.prototux.nothingeven.core.providers.llm.ChatDelta
import net.prototux.nothingeven.core.providers.llm.ChatMessage
import net.prototux.nothingeven.core.providers.llm.ChatRequest
import net.prototux.nothingeven.core.providers.llm.OpenAiChat
import net.prototux.nothingeven.core.providers.llm.OpenAiChatConfig
import net.prototux.nothingeven.core.providers.llm.Role
import net.prototux.nothingeven.core.providers.llm.ToolCall
import net.prototux.nothingeven.core.providers.llm.ToolSpec
import net.prototux.nothingeven.core.providers.llm.complete
import net.prototux.nothingeven.core.providers.translate.LibreTranslate
import net.prototux.nothingeven.core.providers.translate.LibreTranslateConfig
import net.prototux.nothingeven.core.providers.translate.LlmTranslate
import net.prototux.nothingeven.core.providers.translate.LlmTranslateConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class ChatProviderTest {
    private val endpoint = OpenAiEndpoint("http://llm.lan:8080/v1/chat/completions", apiKey = null, model = "qwen3")
    private fun cfg(stream: Boolean = true, thinking: Boolean = false) =
        OpenAiChatConfig(endpoint, temperature = 0.4, maxTokens = 600, stream = stream, enableThinking = thinking)

    private fun MockRequestHandleScope.sse(vararg events: String) =
        respond(events.joinToString("") { "data: $it\n\n" }, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/event-stream"))

    private fun chunk(delta: String, finish: String? = null) =
        """{"choices":[{"index":0,"delta":$delta,"finish_reason":${finish?.let { "\"$it\"" } ?: "null"}}]}"""

    private val ask = ChatRequest(listOf(ChatMessage(Role.System, "be brief"), ChatMessage(Role.User, "hi")))

    @Test
    fun streamsContentDeltasAndHidesReasoning() = runTest {
        var body = ""
        val http = MockHttp { request ->
            body = (request.body as TextContent).text
            sse(
                chunk("""{"role":"assistant"}"""),
                chunk("""{"reasoning_content":"let me think"}"""),
                chunk("""{"content":"Hel"}"""),
                chunk("""{"content":"lo"}""", finish = "stop"),
                "[DONE]",
            )
        }
        val deltas = OpenAiChat(cfg(), http.client("t")).chat(ask).toList()
        assertEquals(listOf(ChatDelta.Text("Hel"), ChatDelta.Text("lo"), ChatDelta.Done("stop")), deltas)
        assertEquals("http://llm.lan:8080/v1/chat/completions", http.requests.single().url.toString())
        assertEquals(null, http.requests.single().headers[HttpHeaders.Authorization], "no key, no header")
        val json = Json.parseToJsonElement(body).jsonObject
        assertEquals("qwen3", json["model"]!!.jsonPrimitive.content)
        assertEquals("true", json["stream"]!!.jsonPrimitive.content)
        assertEquals("600", json["max_tokens"]!!.jsonPrimitive.content)
        assertEquals("false", json["chat_template_kwargs"]!!.jsonObject["enable_thinking"]!!.jsonPrimitive.content)
        assertEquals(listOf("system", "user"), json["messages"]!!.jsonArray.map { it.jsonObject["role"]!!.jsonPrimitive.content })
    }

    @Test
    fun toolCallsArriveInPiecesAndAreAssembled() = runTest {
        val http = MockHttp {
            sse(
                chunk("""{"tool_calls":[{"index":0,"id":"call_a","type":"function","function":{"name":"web_search","arguments":""}}]}"""),
                chunk("""{"tool_calls":[{"index":0,"function":{"arguments":"{\"q\":"}}]}"""),
                chunk("""{"tool_calls":[{"index":1,"id":"call_b","function":{"name":"g2_battery","arguments":"{}"}}]}"""),
                chunk("""{"tool_calls":[{"index":0,"function":{"arguments":"\"rain\"}"}}]}""", finish = "tool_calls"),
                "[DONE]",
            )
        }
        val tool = ToolSpec("web_search", "Search the web", buildJsonObject { put("type", "object") })
        val deltas = OpenAiChat(cfg(), http.client("t")).chat(ask.copy(tools = listOf(tool))).toList()
        assertEquals(
            listOf(
                ChatDelta.ToolCalls(listOf(ToolCall("call_a", "web_search", """{"q":"rain"}"""), ToolCall("call_b", "g2_battery", "{}"))),
                ChatDelta.Done("tool_calls"),
            ),
            deltas,
        )
    }

    @Test
    fun toolResultsAreSentBackInTheOpenAiShape() = runTest {
        var body = ""
        val http = MockHttp { request -> body = (request.body as TextContent).text; sse(chunk("""{"content":"80 %"}"""), "[DONE]") }
        val call = ToolCall("call_a", "g2_battery", "{}")
        val messages = ask.messages + ChatMessage(Role.Assistant, null, toolCalls = listOf(call)) +
            ChatMessage(Role.Tool, """{"battery":80}""", toolCallId = "call_a")
        OpenAiChat(cfg(), http.client("t")).chat(ChatRequest(messages)).toList()
        val sent = Json.parseToJsonElement(body).jsonObject["messages"]!!.jsonArray.map { it.jsonObject }
        val assistant = sent[2]
        assertEquals("null", assistant["content"].toString())
        val fn = assistant["tool_calls"]!!.jsonArray.single().jsonObject["function"]!!.jsonObject
        assertEquals("g2_battery", fn["name"]!!.jsonPrimitive.content)
        assertEquals("call_a", sent[3]["tool_call_id"]!!.jsonPrimitive.content)
        assertEquals("tool", sent[3]["role"]!!.jsonPrimitive.content)
    }

    @Test
    fun aServerThatIgnoresStreamAnswersWithOneJsonBody() = runTest {
        val http = MockHttp {
            respondJson("""{"choices":[{"message":{"role":"assistant","content":" Hello. ","tool_calls":[{"id":"x","function":{"name":"f","arguments":{"a":1}}}]},"finish_reason":"stop"}]}""")
        }
        val deltas = OpenAiChat(cfg(), http.client("t")).chat(ask).toList()
        assertEquals(
            listOf(ChatDelta.Text("Hello."), ChatDelta.ToolCalls(listOf(ToolCall("x", "f", """{"a":1}"""))), ChatDelta.Done("stop")),
            deltas,
        )
    }

    @Test
    fun aModelThatOnlyThoughtIsAnErrorNotAnEmptyAnswer() = runTest {
        val http = MockHttp { sse(chunk("""{"reasoning_content":"hmm"}"""), chunk("""{"reasoning_content":"..."}""", finish = "length"), "[DONE]") }
        val last = OpenAiChat(cfg(thinking = true), http.client("t")).chat(ask).toList().single()
        val error = assertIs<ProviderError.BadResponse>(assertIs<ChatDelta.Failed>(last).error)
        assertTrue("600" in error.message && "thinking" in error.message.lowercase())
    }

    @Test
    fun httpAndInStreamErrorsEndTheStream() = runTest {
        val unauthorized = MockHttp { respondJson("""{"error":{"message":"invalid key"}}""", HttpStatusCode.Unauthorized) }
        val failed = assertIs<ChatDelta.Failed>(OpenAiChat(cfg(), unauthorized.client("t")).chat(ask).toList().single())
        assertEquals(401, (failed.error as ProviderError.Http).status)

        val midStream = MockHttp { sse(chunk("""{"content":"Hi"}"""), """{"error":{"message":"context length exceeded"}}""") }
        val deltas = OpenAiChat(cfg(), midStream.client("t")).chat(ask).toList()
        assertEquals(ChatDelta.Text("Hi"), deltas[0])
        assertTrue("context length" in (assertIs<ChatDelta.Failed>(deltas[1]).error.message))
        assertEquals(2, deltas.size)

        val down = MockHttp { throw kotlinx.io.IOException("refused") }
        assertIs<ProviderError.Network>(assertIs<ChatDelta.Failed>(OpenAiChat(cfg(), down.client("t")).chat(ask).toList().single()).error)
    }

    @Test
    fun nonStreamingRequestsSayStreamFalseAndCompleteJoinsTheText() = runTest {
        var body = ""
        val http = MockHttp { request -> body = (request.body as TextContent).text; respondJson("""{"choices":[{"message":{"content":"Bonjour"},"finish_reason":"stop"}]}""") }
        assertEquals("Bonjour", OpenAiChat(cfg(stream = false), http.client("t")).complete(ask).ok().value)
        assertEquals("false", Json.parseToJsonElement(body).jsonObject["stream"]!!.jsonPrimitive.content)
    }

    @Test
    fun testConnectionChecksTheModelIsListed() = runTest {
        val listed = MockHttp { respondJson("""{"data":[{"id":"qwen3"},{"id":"llama"}]}""") }
        assertTrue("qwen3" in OpenAiChat(cfg(), listed.client("t")).testConnection().ok().value)
        assertEquals("http://llm.lan:8080/v1/models", listed.requests.single().url.toString())
        val other = MockHttp { respondJson("""{"data":[{"id":"llama"}]}""") }
        assertTrue("llama" in OpenAiChat(cfg(), other.client("t")).testConnection().failed().message)
    }

    @Test
    fun llmTranslationFillsThePromptWithLanguageNames() = runTest {
        var body = ""
        val http = MockHttp { request -> body = (request.body as TextContent).text; respondJson("""{"choices":[{"message":{"content":"Good morning"}}]}""") }
        val llm = OpenAiChat(cfg(stream = false), http.client("t"))
        val translate = LlmTranslate(LlmTranslateConfig(cfg(stream = false), "auto", "English", "From {source} to {target}."), llm)
        assertEquals("Good morning", translate.translate("Bonjour", target = "en").ok().value)
        val system = Json.parseToJsonElement(body).jsonObject["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonPrimitive.content
        assertEquals("From the detected language to English.", system)
        assertEquals("", translate.translate("  ").ok().value)
        assertEquals(1, http.requests.size, "blank text is not sent")
    }

    @Test
    fun libreTranslateSendsCodesAndReadsTranslatedText() = runTest {
        var body = JsonObject(emptyMap())
        val http = MockHttp { request ->
            body = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
            respondJson("""{"translatedText":"Hello"}""")
        }
        val libre = LibreTranslate(LibreTranslateConfig("https://lt.lan/", "k", "auto", "English", 30.seconds), http.client("t"))
        assertEquals("Hello", libre.translate("Bonjour", source = "French").ok().value)
        assertEquals("https://lt.lan/translate", http.requests.single().url.toString())
        assertEquals("fr", body["source"]!!.jsonPrimitive.content)
        assertEquals("en", body["target"]!!.jsonPrimitive.content)
        assertEquals("k", body["api_key"]!!.jsonPrimitive.content)
        assertIs<ProviderError.BadResponse>(libre.translate("x", target = "Klingon").failed())
        assertFalse(http.requests.size > 1, "an unknown language is refused before any request")
    }
}
