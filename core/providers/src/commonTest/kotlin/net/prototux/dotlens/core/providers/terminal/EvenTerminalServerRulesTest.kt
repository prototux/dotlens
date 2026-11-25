package net.prototux.nothingeven.core.providers.terminal

import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.providers.MockHttp
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.failed
import net.prototux.nothingeven.core.providers.ok
import net.prototux.nothingeven.core.providers.respondJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** What the even-terminal client session learnt from the real server (P7): error shapes, restarts, idle sessions, update check. */
class EvenTerminalServerRulesTest {
    private fun client(http: MockHttp) = EvenTerminalFactory.create(EvenTerminalConfig("http://192.168.1.20:3456", "tok"), http)

    private fun MockHttp.paths(method: HttpMethod) = requests.filter { it.method == method }.map { it.url.encodedPath }

    @Test
    fun bothErrorShapesGiveTheServersMessage() = runTest {
        val http = MockHttp { req ->
            when (req.url.encodedPath) {
                "/api/status" -> respondJson("""{"error":"Session not found"}""", HttpStatusCode.NotFound)
                "/api/interrupt" -> respondJson("""{"error":{"code":"bad_request","message":"No turn running"}}""", HttpStatusCode.BadRequest)
                "/api/info" -> respondJson("""{"error":{"code":"info_failed"}}""", HttpStatusCode.InternalServerError)
                else -> respondJson("""{"error":null}""", HttpStatusCode.BadGateway)
            }
        }
        val c = client(http)
        assertEquals(ProviderError.Http(404, "Session not found"), c.status("s", null).failed())
        assertEquals(ProviderError.Http(400, "No turn running"), c.interrupt("s", null).failed())
        assertEquals(ProviderError.Http(500, "info_failed"), c.info().failed(), "the code when there is no message")
        assertEquals(ProviderError.Http(502, """{"error":null}"""), c.permission("s", "allow", null).failed(), "no error text: the body")
    }

    @Test
    fun aListingErrorInEitherShapeIsAFailure() = runTest {
        for (body in listOf("""{"sessions":[],"error":"spawn failed"}""", """{"sessions":[],"error":{"code":"x","message":"spawn failed"}}""")) {
            val e = assertIs<ProviderError.BadResponse>(client(MockHttp { respondJson(body) }).sessions().failed())
            assertTrue(e.message.endsWith("spawn failed"), e.message)
        }
        assertEquals(emptyList(), client(MockHttp { respondJson("""{"sessions":[],"error":null}""") }).sessions().ok().value)
    }

    /** `old-1` is listed idle from the agent's history; `/status` does not know it. `live-2` runs on the server. */
    private fun withHistory() = MockHttp { req ->
        when (req.method to req.url.encodedPath) {
            HttpMethod.Get to "/api/sessions" -> respondJson(
                """{"sessions":[{"id":"old-1","title":"Yesterday","provider":"claude","status":"idle"},""" +
                    """{"id":"live-2","title":"Now","provider":"claude","status":"idle"},{"id":"busy-3","title":"Busy","provider":"codex","status":"busy"}]}""",
            )
            HttpMethod.Get to "/api/status" -> when (req.url.parameters["sessionId"]) {
                "live-2" -> respondJson("""{"state":"idle","sessionId":"live-2","provider":"claude"}""")
                else -> respondJson("""{"error":"Session not found"}""", HttpStatusCode.NotFound)
            }
            HttpMethod.Post to "/api/prompt" -> respondJson("""{"ok":true,"sessionId":"live-2","provider":"claude"}""", HttpStatusCode.Accepted)
            else -> respondJson("""{"error":"no route"}""", HttpStatusCode.NotFound)
        }
    }

    @Test
    fun idleSessionsTheServerDidNotStartAreReadOnly() = runTest {
        val http = withHistory()
        val sessions = client(http).sessions().ok().value
        assertEquals(listOf(true, false, false), sessions.map { it.readOnly })
        // Only the idle ones are asked about; a busy session is running by definition.
        assertEquals(listOf("old-1", "live-2"), http.requests.filter { it.url.encodedPath == "/api/status" }.mapNotNull { it.url.parameters["sessionId"] }.sortedDescending())
    }

    @Test
    fun aPromptToAReadOnlySessionIsNeverPosted() = runTest {
        val http = withHistory()
        val c = client(http)
        val refused = c.prompt("continue", sessionId = "old-1", provider = "claude").failed()
        assertTrue(TerminalServer.isReadOnly(refused), "$refused")
        assertTrue("read-only" in refused.message)
        assertEquals(emptyList(), http.paths(HttpMethod.Post), "posting would spawn a resumed copy")

        assertEquals(PromptAccepted("live-2", "claude"), c.prompt("go on", sessionId = "live-2", provider = "claude").ok().value)
        assertEquals(listOf("/api/prompt"), http.paths(HttpMethod.Post))
        assertEquals(PromptAccepted("live-2", "claude"), c.prompt("new", sessionId = null, provider = "claude").ok().value, "a new session needs no check")
        assertEquals(2, http.requests.count { it.url.encodedPath == "/api/status" })
    }

    @Test
    fun aStatusThatCannotBeReadPostsNothing() = runTest {
        val http = MockHttp { respondJson("""{"error":{"code":"internal","message":"boom"}}""", HttpStatusCode.InternalServerError) }
        val e = client(http).prompt("x", sessionId = "s", provider = null).failed()
        assertFalse(TerminalServer.isReadOnly(e))
        assertEquals(emptyList(), http.paths(HttpMethod.Post))
    }

    @Test
    fun theUpdateCheckReadsTheServersKeys() = runTest {
        val ok = MockHttp {
            respondJson(
                """{"checkedAt":"2026-11-20T10:00:00.000Z","currentVersion":"0.10.4","newestVersion":"0.11.0",""" +
                    """"packageName":"even-terminal","updateAvailable":true}""",
            )
        }
        assertEquals(
            UpdateCheck("even-terminal", "0.10.4", "0.11.0", true, "2026-11-20T10:00:00.000Z"),
            client(ok).updateCheck().ok().value,
        )
        assertEquals("/api/update-check", ok.requests.single().url.encodedPath)
        val soft = MockHttp {
            respondJson("""{"checkedAt":1763632800000,"currentVersion":"0.10.4","newestVersion":null,"packageName":"even-terminal","updateAvailable":null,"error":"ENOTFOUND"}""")
        }
        assertEquals(
            UpdateCheck("even-terminal", "0.10.4", null, null, "1763632800000", error = "ENOTFOUND"),
            client(soft).updateCheck().ok().value,
        )
    }

    @Test
    fun afterAServerRestartTheReusedIdsAreNewEventsWhileReplaysAreStillDropped() = runTest {
        fun event(id: Int, text: String) = listOf("id: $id", """data: {"type":"text_delta","text":"$text"}""", "")
        val scripts = ArrayDeque(
            listOf(
                listOf(":ok", "") + event(1, "a") + event(2, "b"),
                // A reconnect: the replay repeats 1 and 2.
                listOf(":ok", "") + event(1, "a") + event(2, "b"),
                // The server restarted: ids start over with new content, and a status with id 2 is a new type.
                listOf(":ok", "") + event(1, "c") + listOf("id: 2", """data: {"type":"status","state":"idle"}""", "") + listOf<String?>(null),
            ),
        )
        val stream = EventStream({
            kotlinx.coroutines.flow.flow {
                val script = scripts.removeFirstOrNull() ?: throw TerminalHttpException(502, "gone")
                for (line in script) if (line == null) kotlinx.coroutines.awaitCancellation() else emit(line)
            }
        })
        val events = stream.items().take(9).toList().filterIsInstance<StreamItem.Event>()
        assertEquals(
            listOf(TerminalEvent.TextDelta("a"), TerminalEvent.TextDelta("b"), TerminalEvent.TextDelta("c"), TerminalEvent.Status(Phase.Idle)),
            events.map { it.event },
        )
        assertEquals(listOf(1L, 2L, 1L, 2L), events.map { it.id })
    }
}
