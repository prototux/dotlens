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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.prototux.nothingeven.core.providers.MockHttp
import net.prototux.nothingeven.core.providers.failed
import net.prototux.nothingeven.core.providers.ok
import net.prototux.nothingeven.core.providers.respondJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * [EvenTerminalClient] against agentd, the even-terminal drop-in (I108): the same routes plus `liveness`, `drive`
 * and `canApprove`, 409s with a `code`, `toolUseId` on answers, `expired` decisions, other providers (`pi`).
 * Fixtures follow agentd's description of its API.
 */
class AgentdClientTest {
    private val sessionsJson = """{"sessions":[""" +
        """{"id":"t-tmux","title":"In tmux","provider":"claude","status":"busy","liveness":"terminal","drive":"tmux","canApprove":true},""" +
        """{"id":"t-none","title":"Bare terminal","provider":"claude","status":"idle","liveness":"terminal","drive":"none","canApprove":false},""" +
        """{"id":"hosted","title":"Hosted","provider":"claude","status":"idle","liveness":"hosted","drive":"hosted","canApprove":true},""" +
        """{"id":"ended","title":"Last week","provider":"codex","status":"idle","liveness":"ended","drive":"hosted","canApprove":false},""" +
        """{"id":"unk","title":"Who knows","provider":"claude","status":"idle","liveness":"unknown","drive":"none","canApprove":false},""" +
        """{"id":"pi-1","title":"Pi job","provider":"pi","status":"idle","liveness":"zombie","drive":"inbox"}]}"""

    private fun statusJson(id: String) = when (id) {
        "t-none" -> """{"state":"idle","sessionId":"t-none","provider":"claude","liveness":"terminal","drive":"none","canApprove":false}"""
        "ended" -> """{"state":"idle","sessionId":"ended","provider":"codex","liveness":"ended","drive":"hosted","canApprove":false}"""
        "unk" -> """{"state":"idle","sessionId":"unk","provider":"claude","liveness":"unknown","drive":"none","canApprove":false}"""
        else -> """{"state":"idle","sessionId":"$id","provider":"claude","liveness":"terminal","drive":"tmux","canApprove":true}"""
    }

    private val sse = ":ok\n\n" +
        "id: 1\ndata: {\"type\":\"permission_request\",\"toolName\":\"Bash\",\"description\":\"make\",\"toolUseId\":\"toolu_01\"," +
        "\"options\":[{\"text\":\"Allow\",\"key\":\"allow\"},{\"text\":\"Deny\",\"key\":\"deny\"}]}\n\n" +
        "id: 2\ndata: {\"type\":\"permission_result\",\"toolName\":\"Bash\",\"summary\":\"make\",\"decision\":\"expired\"}\n\n" +
        "id: 3\ndata: {\"type\":\"question_answer\",\"answers\":{}}\n\n"

    private fun agentd(prompt: String = """{"ok":true,"sessionId":"ended","provider":"codex"}""", promptStatus: HttpStatusCode = HttpStatusCode.Accepted) =
        MockHttp { req ->
            when (req.method to req.url.encodedPath) {
                HttpMethod.Get to "/api/sessions" -> respondJson(sessionsJson)
                HttpMethod.Get to "/api/status" -> respondJson(statusJson(req.url.parameters["sessionId"].orEmpty()))
                HttpMethod.Post to "/api/prompt" -> respondJson(prompt, promptStatus)
                HttpMethod.Post to "/api/permission-response", HttpMethod.Post to "/api/question-response" ->
                    if ("toolUseId" in (req.body as TextContent).text) {
                        respondJson("""{"error":"No pending request toolu_old","code":"request_not_pending"}""", HttpStatusCode.Conflict)
                    } else {
                        respondJson("""{"ok":true}""")
                    }
                HttpMethod.Get to "/api/events" -> respond(ByteReadChannel(sse), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/event-stream"))
                else -> respondJson("""{"error":"no route"}""", HttpStatusCode.NotFound)
            }
        }

    private fun client(http: MockHttp) = EvenTerminalFactory.create(EvenTerminalConfig("http://127.0.0.1:3456", "tok"), http)

    private fun HttpRequestData.json(): JsonObject = Json.parseToJsonElement((body as TextContent).text).jsonObject

    private fun MockHttp.posts() = requests.filter { it.method == HttpMethod.Post }

    @Test
    fun livenessDecidesWhichListedSessionsArePromptable() = runTest {
        val http = agentd()
        val sessions = client(http).sessions().ok().value
        assertEquals(
            listOf(
                "t-tmux" to false, "t-none" to true, "hosted" to false, "ended" to false, "unk" to true, "pi-1" to true,
            ),
            sessions.map { it.id to it.readOnly },
        )
        val tmux = sessions.first()
        assertEquals(AgentSession("t-tmux", "In tmux", "claude", AgentState.Busy, false, Liveness.Terminal, "tmux", true), tmux)
        val pi = sessions.last()
        assertEquals("pi", pi.provider, "another provider is listed by its name")
        assertEquals(Liveness.Unknown, pi.liveness, "a liveness this client does not know is never prompted")
        assertNull(pi.canApprove)
        assertEquals(emptyList(), http.requests.filter { it.url.encodedPath == "/api/status" }, "the listing's own fields decide")
    }

    @Test
    fun aPromptIsPostedOnlyToSessionsThatTakeOne() = runTest {
        val http = agentd()
        val c = client(http)
        for (id in listOf("t-none", "unk")) {
            val refused = c.prompt("go on", id, "claude").failed()
            assertTrue(TerminalServer.isReadOnly(refused), "$id: $refused")
        }
        assertEquals(emptyList(), http.posts(), "never posted: agentd would refuse or fork it")
        assertEquals(PromptAccepted("ended", "codex"), c.prompt("go on", "ended", "codex").ok().value, "an ended session resumes in place, same id")
        c.prompt("go on", "t-tmux", "claude").ok()
        assertEquals(listOf("ended", "t-tmux"), http.posts().map { it.json()["sessionId"]!!.jsonPrimitive.content })
    }

    @Test
    fun aLiveSessionThatCannotTakeThePromptIsASessionLiveConflict() = runTest {
        val http = agentd("""{"error":"Session is waiting for an answer in the terminal","code":"session_live"}""", HttpStatusCode.Conflict)
        val e = client(http).prompt("go on", "t-tmux", "claude").failed()
        assertTrue(TerminalServer.isSessionLive(e), "$e")
        assertFalse(TerminalServer.isReadOnly(e))
        assertFalse(TerminalServer.isNotPending(e))
        assertEquals("Session is waiting for an answer in the terminal", e.message)
    }

    @Test
    fun answersCarryTheToolUseIdAndAGoneRequestIsNotPending() = runTest {
        val http = agentd()
        val c = client(http)
        val stale = c.permission("t-tmux", "allow", "claude", toolUseId = "toolu_old").failed()
        assertTrue(TerminalServer.isNotPending(stale), "$stale")
        assertFalse(TerminalServer.isSessionLive(stale))
        assertTrue(TerminalServer.isNotPending(c.answer("t-tmux", mapOf("Which DB?" to "SQLite"), "claude", toolUseId = "toolu_old").failed()))
        c.permission("t-tmux", "allow", "claude").ok()
        c.permission("t-tmux", "allow", "claude", toolUseId = "").ok()
        val bodies = http.posts().map { it.json() }
        assertEquals(listOf("toolu_old", "toolu_old", null, null), bodies.map { it["toolUseId"]?.jsonPrimitive?.content })
    }

    @Test
    fun theStreamCarriesTerminalRequestsAndTheirExpiry() = runTest {
        val http = agentd()
        // MockEngine answers on its own threads, so this runs in real time.
        val items = withContext(Dispatchers.Default) { withTimeout(10.seconds) { client(http).events("t-tmux", "claude").take(4).toList() } }
        val events = items.drop(1).map { assertIs<StreamItem.Event>(it).event }
        val request = assertIs<TerminalEvent.PermissionRequest>(events[0])
        assertEquals("toolu_01", request.toolUseId)
        assertEquals(TerminalEvent.PermissionResult("Bash", "make", "expired"), events[1])
        assertEquals(TerminalEvent.QuestionAnswer(emptyMap()), events[2])
    }

    @Test
    fun otherProvidersAreAskedWithTheirOwnName() = runTest {
        val http = agentd()
        client(http).status("pi-1", "pi").ok()
        assertEquals("pi", http.requests.single().url.parameters["provider"])
    }
}
