package net.prototux.nothingeven.core.providers.terminal

import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.accept
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.prepareGet
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.utils.io.readUTF8Line
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.prototux.nothingeven.core.providers.ConnectionTest
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.http.ERROR_BODY_CHARS
import net.prototux.nothingeven.core.providers.http.arr
import net.prototux.nothingeven.core.providers.http.guarded
import net.prototux.nothingeven.core.providers.http.obj
import net.prototux.nothingeven.core.providers.http.parseJson
import net.prototux.nothingeven.core.providers.http.prim
import net.prototux.nothingeven.core.providers.http.redact
import net.prototux.nothingeven.core.providers.http.str
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * [url] is the server root (`http://192.168.1.20:3456`, no token: [EvenTerminalPairing] strips it). [token] is
 * the bearer token from the SecretStore; [providers] the agents offered, the server's default first.
 */
data class EvenTerminalConfig(
    val url: String,
    val token: String,
    val providers: List<String> = listOf(CLAUDE, CODEX),
    val timeout: Duration = DEFAULT_TIMEOUT,
) {
    override fun toString(): String = "EvenTerminalConfig(${redact(url)}, providers=$providers, token=${if (token.isEmpty()) "none" else "set"})"

    companion object {
        const val CLAUDE = "claude"
        const val CODEX = "codex"

        /** The provider names the server's route guard accepts (api doc §3). */
        val PROVIDERS = listOf(CLAUDE, "claude-sync", CODEX)

        val DEFAULT_TIMEOUT: Duration = 15.seconds
    }
}

/**
 * Client of Even's even-terminal server (decision D34; wire protocol from `docs/specs/even-terminal-api.md`, nothing
 * copied). The token only ever travels in the `Authorization` header, never as `?token=` (§7: query strings leak
 * into logs), and never appears in a message.
 */
class EvenTerminalClient(
    private val cfg: EvenTerminalConfig,
    private val http: HttpClient,
    private val silence: Duration = EventStream.SILENCE,
) : TerminalServer, ConnectionTest {
    private val root = cfg.url.trim().trimEnd('/')
    private val host = redact(root)

    override val agents: List<String> = cfg.providers

    override suspend fun info(provider: String?): ProviderResult<ServerInfo> = call {
        val r = http.get("$root/api/info") { request(); parameter("provider", provider) }
        json(r) { o ->
            ServerInfo(o["provider"].str().orEmpty(), o["version"].str().orEmpty(), o["model"].str().orEmpty())
        }
    }

    /**
     * The listed sessions. With agentd's `liveness` the session's own fields decide [AgentSession.readOnly]
     * ([TerminalServer.promptable]); without it (plain even-terminal) each idle one is checked with `/status`: a
     * 404 there means the server did not start it in this run (it lists sessions from the agents' own history).
     */
    override suspend fun sessions(limit: Int): ProviderResult<List<AgentSession>> {
        val listed: ProviderResult<List<AgentSession>> = call {
            val r = http.get("$root/api/sessions") { request(); parameter("limit", limit) }
            json(r) { o ->
                // The server answers 200 with an `error` when it could not list (api doc §3).
                errorText(o["error"])?.let { e -> if (o["sessions"].arr().isNullOrEmpty()) return@call failed(e) }
                o["sessions"].arr().orEmpty().mapNotNull { e ->
                    val s = e.obj() ?: return@mapNotNull null
                    val id = s["id"].str() ?: return@mapNotNull null
                    val liveness = liveness(s["liveness"].str())
                    val drive = s["drive"].str()
                    AgentSession(
                        id, s["title"].str().orEmpty(), s["provider"].str() ?: agents.first(), state(s["status"].str()),
                        readOnly = TerminalServer.promptable(liveness, drive) == false,
                        liveness = liveness, drive = drive, canApprove = s["canApprove"].prim()?.booleanOrNull,
                    )
                }
            }
        }
        val sessions = when (listed) {
            is ProviderResult.Failed -> return listed
            is ProviderResult.Ok -> listed.value
        }
        return ProviderResult.Ok(coroutineScope { sessions.map { s -> async { if (s.state == AgentState.Idle && s.liveness == null) checked(s) else s } }.awaitAll() })
    }

    /** [s] marked read-only when `/status` does not know it; any other failure leaves it as listed ([prompt] checks again). */
    private suspend fun checked(s: AgentSession): AgentSession = when (val r = status(s.id, s.provider)) {
        is ProviderResult.Failed -> if (TerminalServer.isReadOnly(r.error)) s.copy(readOnly = true) else s
        is ProviderResult.Ok -> s
    }

    override suspend fun status(sessionId: String, provider: String?): ProviderResult<AgentState> = when (val r = live(sessionId, provider)) {
        is ProviderResult.Failed -> r
        is ProviderResult.Ok -> ProviderResult.Ok(r.value.state, r.problems)
    }

    /** `/status`: the state, and agentd's liveness and drive when it sends them. */
    private suspend fun live(sessionId: String, provider: String?): ProviderResult<Live> = call {
        val r = http.get("$root/api/status") { request(); parameter("sessionId", sessionId); parameter("provider", provider) }
        json(r) { o -> Live(state(o["state"].str()), liveness(o["liveness"].str()), o["drive"].str()) }
    }

    private class Live(val state: AgentState, val liveness: Liveness?, val drive: String?)

    /**
     * A prompt to an existing session asks `/status` first and posts only when the session takes prompts: on plain
     * even-terminal when the server runs it (for one it merely lists, not started in this run or from before a
     * restart, `/prompt` would spawn a resumed copy, which costs a whole new agent context); on agentd by its
     * liveness ([TerminalServer.promptable]). Never posted otherwise; a 404 is returned ([TerminalServer.isReadOnly]).
     * agentd may still refuse with a 409 `session_live` ([TerminalServer.isSessionLive]).
     */
    override suspend fun prompt(text: String, sessionId: String?, provider: String?): ProviderResult<PromptAccepted> {
        if (sessionId != null) {
            when (val live = live(sessionId, provider)) {
                is ProviderResult.Failed -> return if (TerminalServer.isReadOnly(live.error)) {
                    readOnly("this server did not start it")
                } else {
                    live
                }
                is ProviderResult.Ok -> if (TerminalServer.promptable(live.value.liveness, live.value.drive) == false) {
                    return readOnly("its terminal cannot be driven from here (${live.value.liveness?.name?.lowercase()}, drive ${live.value.drive ?: "none"})")
                }
            }
        }
        return call {
            val r = post("/api/prompt") {
                put("text", text)
                sessionId?.let { put("sessionId", it) }
                provider?.let { put("provider", it) }
            }
            json(r) { o ->
                val id = o["sessionId"].str() ?: return@call failed("no sessionId in the answer")
                PromptAccepted(id, o["provider"].str() ?: provider ?: agents.first())
            }
        }
    }

    private fun readOnly(why: String) = ProviderResult.Failed(ProviderError.Http(TerminalServer.NOT_FOUND, "$host: read-only session: $why"))

    /** Keys as the real server sends them: `checkedAt`, `currentVersion`, `newestVersion`, `packageName`, `updateAvailable`. */
    override suspend fun updateCheck(): ProviderResult<UpdateCheck> = call {
        val r = http.get("$root/api/update-check") { request() }
        json(r) { o ->
            UpdateCheck(
                packageName = o["packageName"].str(),
                currentVersion = o["currentVersion"].str(),
                newestVersion = o["newestVersion"].str(),
                updateAvailable = o["updateAvailable"].prim()?.booleanOrNull,
                checkedAt = o["checkedAt"].str(),
                error = errorText(o["error"]),
            )
        }
    }

    override suspend fun permission(sessionId: String, decision: String, provider: String?, toolUseId: String?): ProviderResult<Unit> = call {
        ok(post("/api/permission-response") { session(sessionId, provider); put("decision", decision); toolUse(toolUseId) })
    }

    /** `answer` is a JSON string of the answers map (api doc §3), not an object. */
    override suspend fun answer(sessionId: String, answers: Map<String, String>, provider: String?, toolUseId: String?): ProviderResult<Unit> = call {
        val map = JsonObject(answers.mapValues { JsonPrimitive(it.value) })
        ok(post("/api/question-response") { session(sessionId, provider); put("answer", map.toString()); toolUse(toolUseId) })
    }

    override suspend fun interrupt(sessionId: String, provider: String?): ProviderResult<Unit> = call {
        ok(post("/api/interrupt") { session(sessionId, provider) })
    }

    override fun events(sessionId: String, provider: String?): Flow<StreamItem> =
        EventStream({ lines(sessionId, provider) }, silence).items()

    override suspend fun testConnection(): ProviderResult<String> = when (val r = info()) {
        is ProviderResult.Failed -> r
        is ProviderResult.Ok -> ProviderResult.Ok("$host: even-terminal ${r.value.version}, ${r.value.provider} ${r.value.model}".trim())
    }

    private fun lines(sessionId: String, provider: String?): Flow<String> = flow {
        http.prepareGet("$root/api/events") {
            auth()
            accept(ContentType.Text.EventStream)
            parameter("sessionId", sessionId)
            parameter("needReplay", "true")
            parameter("provider", provider)
            // The stream lasts as long as the session is watched; EventStream detects a dead one.
            timeout { connectTimeoutMillis = cfg.timeout.inWholeMilliseconds }
        }.execute { response ->
            if (!response.status.isSuccess()) {
                throw TerminalHttpException(response.status.value, response.bodyAsText().take(ERROR_BODY_CHARS))
            }
            val body = response.bodyAsChannel()
            while (true) emit(body.readUTF8Line(MAX_LINE) ?: break)
        }
    }

    private fun HttpRequestBuilder.auth() {
        header(HttpHeaders.Authorization, "Bearer ${cfg.token}")
    }

    /** A plain call: the token and a bound on the whole request. */
    private fun HttpRequestBuilder.request() {
        auth()
        timeout { requestTimeoutMillis = cfg.timeout.inWholeMilliseconds }
    }

    private suspend fun post(path: String, body: JsonObjectBuilder.() -> Unit): HttpResponse =
        http.post("$root$path") {
            request()
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject(body).toString())
        }

    private fun JsonObjectBuilder.session(sessionId: String, provider: String?) {
        put("sessionId", sessionId)
        provider?.let { put("provider", it) }
    }

    /** agentd's `toolUseId`: the answer goes to that request only. Plain even-terminal ignores the field. */
    private fun JsonObjectBuilder.toolUse(toolUseId: String?) {
        toolUseId?.takeIf { it.isNotBlank() }?.let { put("toolUseId", it) }
    }

    private suspend fun <T> call(block: suspend () -> ProviderResult<T>): ProviderResult<T> = guarded(host, block)

    private suspend inline fun <T> json(r: HttpResponse, read: (JsonObject) -> T): ProviderResult<T> {
        if (!r.status.isSuccess()) return failure(r)
        val o = parseJson(r.bodyAsText()).obj() ?: return failed("not a JSON object")
        return ProviderResult.Ok(read(o))
    }

    private suspend fun ok(r: HttpResponse): ProviderResult<Unit> = if (r.status.isSuccess()) ProviderResult.Ok(Unit) else failure(r)

    /** The server's error message says more than the status ([errorText]: both of its shapes), with agentd's `code`. */
    private suspend fun failure(r: HttpResponse): ProviderResult.Failed {
        val text = r.bodyAsText()
        val o = runCatching { parseJson(text).obj() }.getOrNull()
        val message = errorText(o?.get("error"))
        return ProviderResult.Failed(ProviderError.Http(r.status.value, message ?: text.take(ERROR_BODY_CHARS), o?.get("code").str()))
    }

    private fun failed(why: String) = ProviderResult.Failed(ProviderError.BadResponse("$host: $why"))

    private fun state(s: String?): AgentState = when (s) {
        "idle" -> AgentState.Idle
        "busy" -> AgentState.Busy
        "awaiting" -> AgentState.Awaiting
        else -> AgentState.Unknown
    }

    /** agentd's `liveness`; a value this client does not know is [Liveness.Unknown] (never prompted). */
    private fun liveness(s: String?): Liveness? = when (s) {
        null -> null
        "terminal" -> Liveness.Terminal
        "hosted" -> Liveness.Hosted
        "ended" -> Liveness.Ended
        else -> Liveness.Unknown
    }

    private companion object {
        /** Longest SSE line accepted; a `tool_end` with its output is the largest message. */
        const val MAX_LINE = 1 shl 20
    }
}

/**
 * even-terminal answers errors in two shapes, both seen from the real server: `{"error":"text"}` and
 * `{"error":{"code":"…","message":"…"}}` (api doc §2-§3). The text, else the message, else the code; null when
 * there is no error (absent, `null` or blank).
 */
internal fun errorText(e: JsonElement?): String? = when (e) {
    is JsonObject -> e["message"].str()?.takeIf { it.isNotBlank() } ?: e["code"].str()?.takeIf { it.isNotBlank() } ?: e.toString()
    else -> e.str()?.takeIf { it.isNotBlank() }
}
