package net.prototux.nothingeven.core.providers.terminal

import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.prototux.nothingeven.core.providers.MockHttp
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.failed
import net.prototux.nothingeven.core.providers.ok
import net.prototux.nothingeven.core.providers.respondJson
import net.prototux.nothingeven.core.providers.settings.SchemaResult
import net.prototux.nothingeven.core.providers.settings.SettingValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** [EvenTerminalClient] against a fake even-terminal on a Ktor MockEngine (routes of the api doc §3-§4). */
class EvenTerminalClientTest {
    private val token = "0123456789abcdef0123456789abcdef"

    private val sse = ":ok\n\n" +
        "id: 1\ndata: {\"type\":\"user_prompt\",\"text\":\"fix it\"}\n\n" +
        ":heartbeat\n\n" +
        "id: 2\ndata: {\"type\":\"status\",\"state\":\"think_start\"}\n\n" +
        "id: 3\ndata: {\"type\":\"text_delta\",\"text\":\"Done.\"}\n\n"

    private fun fake() = MockHttp { req ->
        if (req.headers[HttpHeaders.Authorization] != "Bearer $token") {
            return@MockHttp respondJson("""{"error":{"code":"auth_failed","message":"Unauthorized"}}""", HttpStatusCode.Unauthorized)
        }
        when (req.method to req.url.encodedPath) {
            HttpMethod.Get to "/api/sessions" -> respondJson(
                """{"sessions":[{"id":"aa-1","title":"Fix the build","timestamp":"t","cwd":"/src","provider":"claude","status":"busy"},""" +
                    """{"id":"bb-2","title":"","provider":"codex","status":"awaiting"},{"title":"no id"}]}""",
            )
            HttpMethod.Get to "/api/info" -> respondJson("""{"account":{},"model":"opus","version":"0.10.4","provider":"claude"}""")
            HttpMethod.Post to "/api/prompt" -> respondJson("""{"ok":true,"sessionId":"new-3","provider":"claude"}""", HttpStatusCode.Accepted)
            HttpMethod.Post to "/api/question-response" -> respondJson("""{"ok":true}""")
            HttpMethod.Post to "/api/permission-response" ->
                respondJson("""{"error":{"code":"bad_request","message":"No permission pending"}}""", HttpStatusCode.BadRequest)
            HttpMethod.Get to "/api/events" -> respond(ByteReadChannel(sse), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/event-stream"))
            else -> respondJson("""{"error":{"code":"not_found","message":"no route"}}""", HttpStatusCode.NotFound)
        }
    }

    private fun client(http: MockHttp, t: String = token) =
        EvenTerminalFactory.create(EvenTerminalConfig("http://192.168.1.20:3456/", t), http) as EvenTerminalClient

    private fun HttpRequestData.json() = Json.parseToJsonElement((body as TextContent).text).jsonObject

    @Test
    fun theTokenTravelsInTheHeaderOnly() = runTest {
        val http = fake()
        val sessions = client(http).sessions().ok().value
        assertEquals(
            listOf(AgentSession("aa-1", "Fix the build", "claude", AgentState.Busy), AgentSession("bb-2", "", "codex", AgentState.Awaiting)),
            sessions,
        )
        val req = http.requests.single()
        assertEquals("10", req.url.parameters["limit"])
        assertFalse(req.url.toString().contains(token))
        assertEquals(listOf("provider:terminal/even_terminal"), http.callers)
    }

    @Test
    fun aWrongTokenIsAnHttpErrorWithTheServersMessageAndNoToken() = runTest {
        val e = assertIs<ProviderError.Http>(client(fake(), t = "wrong").info().failed())
        assertEquals(401, e.status)
        assertEquals("Unauthorized", e.message)
        assertFalse("wrong" in e.message)
    }

    @Test
    fun promptsAndRepliesPostTheApiBodies() = runTest {
        val http = fake()
        val c = client(http)
        assertEquals(PromptAccepted("new-3", "claude"), c.prompt("list files", sessionId = null, provider = "claude").ok().value)
        assertEquals(Unit, c.answer("aa-1", mapOf("Which DB?" to "SQLite"), "claude").ok().value)
        val pending = assertIs<ProviderError.Http>(c.permission("aa-1", "allow", null).failed())
        assertEquals("No permission pending", pending.message)

        val (prompt, answer, permission) = http.requests.map { it.json() }
        assertEquals("list files", prompt["text"]!!.jsonPrimitive.content)
        assertFalse("sessionId" in prompt)
        // `answer` is the answers map as a JSON string.
        assertEquals("""{"Which DB?":"SQLite"}""", answer["answer"]!!.jsonPrimitive.content)
        assertTrue(answer["answer"]!!.jsonPrimitive.isString)
        assertEquals("allow", permission["decision"]!!.jsonPrimitive.content)
        assertFalse("provider" in permission)
    }

    @Test
    fun theEventStreamAsksForTheReplayAndParsesEvents() = runTest {
        val http = fake()
        // MockEngine answers on its own threads, so this runs in real time.
        val items = withContext(Dispatchers.Default) { withTimeout(10.seconds) { client(http).events("aa-1", "claude").take(4).toList() } }
        assertEquals(StreamItem.Connected, items[0])
        assertEquals(
            listOf(TerminalEvent.UserPrompt("fix it"), TerminalEvent.Status(Phase.ThinkStart), TerminalEvent.TextDelta("Done.")),
            items.drop(1).map { (it as StreamItem.Event).event },
        )
        val req = http.requests.first()
        assertEquals("true", req.url.parameters["needReplay"])
        assertEquals("aa-1", req.url.parameters["sessionId"])
        assertEquals(null, req.url.parameters["token"])
    }

    @Test
    fun thePairingUrlIsSplitIntoServerAndToken() {
        val p = EvenTerminalPairing.parse(" http://192.168.1.20:3456?token=$token&defaultProvider=codex&name=Work%20Mac ").getOrThrow()
        assertEquals(EvenTerminalPairing("http://192.168.1.20:3456", token, "codex", "Work Mac"), p)
        assertFalse(token in p.toString())
        assertTrue(EvenTerminalPairing.parse("http://192.168.1.20:3456").isFailure)
        assertTrue(EvenTerminalPairing.parse("ftp://host?token=x").isFailure)
        assertTrue(EvenTerminalPairing.parse("hello").isFailure)
    }

    @Test
    fun theFactoryNeedsTheTokenAndKeepsItOutOfTheUrl() {
        val raw = mapOf("url" to SettingValue.Text("http://192.168.1.20:3456?token=$token"))
        assertIs<SchemaResult.Invalid>(EvenTerminalFactory.schema.resolve(raw))
        val values = assertIs<SchemaResult.Valid>(
            EvenTerminalFactory.schema.resolve(raw + ("token" to SettingValue.Text(token)) + ("default_provider" to SettingValue.Text("codex"))),
        ).values
        val cfg = EvenTerminalFactory.config(values)
        assertEquals("http://192.168.1.20:3456", cfg.url)
        assertEquals(listOf("codex", "claude"), cfg.providers)
        assertFalse(token in cfg.toString())
    }
}
