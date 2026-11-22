package net.prototux.nothingeven.core.features.terminal

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import net.prototux.nothingeven.core.device.terminal.TerminalAgent
import net.prototux.nothingeven.core.device.terminal.TerminalError
import net.prototux.nothingeven.core.device.terminal.TerminalPort
import net.prototux.nothingeven.core.device.terminal.TerminalRequest
import net.prototux.nothingeven.core.device.terminal.TerminalSessionItem
import net.prototux.nothingeven.core.device.terminal.TerminalSessionState
import net.prototux.nothingeven.core.device.terminal.TerminalUpdate
import net.prototux.nothingeven.core.device.terminal.TerminalVoice
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.terminal.AgentSession
import net.prototux.nothingeven.core.providers.terminal.AgentState
import net.prototux.nothingeven.core.providers.terminal.StreamItem
import net.prototux.nothingeven.core.providers.terminal.TerminalServer

/**
 * One run of the Terminal feature. Everything happens on one loop over [inputs] (the wearer's requests, the
 * watched session's events, finished transcriptions), so no state is shared between coroutines; slow work
 * (the event stream, speech-to-text) runs beside it and reports back as an input. One session is watched at a
 * time: the one the wearer switched to or started.
 */
internal class TerminalEngine(
    private val port: TerminalPort,
    private val deps: TerminalDeps,
    private val voice: VoiceInput,
    private val log: (String) -> Unit,
) {
    private sealed interface Input {
        class Request(val r: TerminalRequest) : Input

        class Streamed(val generation: Int, val item: StreamItem) : Input

        /** A stop ended the recording; null: nothing understood. */
        class Heard(val text: String?) : Input

        class Confirmed(val text: String?) : Input
    }

    private class Watched(val serverId: String, val provider: String, val glassesId: Int, val mapper: TerminalMapper, val job: Job)

    private val inputs = Channel<Input>(Channel.UNLIMITED)
    private val queue = UpdateQueue()
    private val ids = SessionIds()
    private val queryIds = QueryIds()

    private var server: TerminalServer? = null
    private var sessions: List<AgentSession> = emptyList()
    private var watched: Watched? = null
    private var generation = 0
    private var offline = false

    /** The agent a pending new session will use (from 1), set by a new-session request until its first prompt. */
    private var newAgent: Int? = null

    suspend fun run(): Unit = coroutineScope {
        launch { queue.drain(port::send) { u, r -> log("terminal: ${u::class.simpleName} not shown: $r") } }
        launch { port.requests.collect { inputs.send(Input.Request(it)) } }
        for (input in inputs) {
            when (input) {
                is Input.Request -> request(input.r, this)
                is Input.Streamed -> if (input.generation == generation) streamed(input.item)
                is Input.Heard -> heard(input.text)
                is Input.Confirmed -> confirmed(input.text, this)
            }
        }
    }

    private suspend fun request(r: TerminalRequest, scope: CoroutineScope) {
        when (r) {
            TerminalRequest.Start -> start()
            TerminalRequest.Exit -> exit()
            is TerminalRequest.SwitchSession -> switchTo(r.session, scope)
            is TerminalRequest.NewSession -> {
                newAgent = r.agent
                send(TerminalUpdate.NewSessionStart(r.agent))
            }
            TerminalRequest.CancelNewSession -> newAgent = null
            is TerminalRequest.Voice -> voiceCommand(r.command, scope)
            is TerminalRequest.QueryReply -> reply(r.query, r.option)
            is TerminalRequest.Interrupt -> interrupt(r.session)
            is TerminalRequest.Display -> log("terminal: glasses show ${r.display}, session ${r.session}, overlay ${r.overlay}")
            is TerminalRequest.Other -> log("terminal: ${r.what}")
        }
    }

    private suspend fun start() {
        val s = deps.server() ?: return send(TerminalUpdate.Close(TerminalError.NoHost)).also { log("terminal: no agent server is set") }
        server = s
        when (val r = s.sessions()) {
            is ProviderResult.Failed -> {
                log("terminal: session list failed: ${r.error.message}")
                send(TerminalUpdate.Close(errorOf(r.error)))
            }
            is ProviderResult.Ok -> {
                sessions = r.value
                send(TerminalUpdate.Open(agents(s), items(), watched?.glassesId ?: 0))
            }
        }
    }

    private suspend fun exit() {
        stopWatching()
        voice.cancel()
        newAgent = null
        queue.clear()
    }

    private suspend fun switchTo(glassesId: Int, scope: CoroutineScope) {
        val s = server
        val serverId = ids.server(glassesId)
        if (s == null || serverId == null) return send(TerminalUpdate.SwitchResult(ok = false))
        watch(s, serverId, providerOf(serverId, s), glassesId, scope)
        send(TerminalUpdate.SwitchResult(ok = true))
        send(TerminalUpdate.SessionChanged(glassesId))
    }

    private fun watch(s: TerminalServer, serverId: String, provider: String, glassesId: Int, scope: CoroutineScope) {
        stopWatching()
        val gen = ++generation
        val job = scope.launch { s.events(serverId, provider).collect { inputs.send(Input.Streamed(gen, it)) } }
        watched = Watched(serverId, provider, glassesId, TerminalMapper(glassesId, queryIds), job)
    }

    private fun stopWatching() {
        watched?.job?.cancel()
        watched = null
        generation++
        offline = false
    }

    private suspend fun streamed(item: StreamItem) {
        val w = watched ?: return
        when (item) {
            is StreamItem.Event -> queue.offer(w.mapper.map(item.event))
            StreamItem.Connected -> offline = false
            is StreamItem.Down -> if (!offline) {
                offline = true
                log("terminal: event stream down (${item.why}), retrying")
                send(TerminalUpdate.Error(TerminalError.HostOffline))
            }
        }
    }

    private suspend fun voiceCommand(command: TerminalVoice, scope: CoroutineScope) {
        when (command) {
            TerminalVoice.Start -> if (!voice.start()) send(TerminalUpdate.Error(TerminalError.AsrFailed))
            TerminalVoice.StopManual, TerminalVoice.StopTimeout -> {
                val transcript = voice.stop()
                scope.launch { inputs.send(Input.Heard(transcript.await())) }
            }
            TerminalVoice.Confirm -> {
                val transcript = voice.stop()
                scope.launch { inputs.send(Input.Confirmed(transcript.await())) }
            }
            TerminalVoice.Cancel -> voice.cancel()
        }
    }

    private suspend fun heard(text: String?) {
        if (text == null) send(TerminalUpdate.Error(TerminalError.AsrFailed))
        else send(TerminalUpdate.Asr(text, sentenceFinal = true, allFinal = true))
    }

    private suspend fun confirmed(text: String?, scope: CoroutineScope) {
        voice.cancel()
        if (text == null) return send(TerminalUpdate.Error(TerminalError.AsrFailed))
        prompt(text, scope)
    }

    /**
     * To the watched session, or a new one when the wearer asked for one or watches none. A read-only session (the
     * server lists it but did not start it) is never prompted: that would resume a costly copy of it.
     */
    private suspend fun prompt(text: String, scope: CoroutineScope) {
        val s = server ?: return send(TerminalUpdate.Error(TerminalError.NoHost))
        val w = watched
        val agent = newAgent
        if (w != null && agent == null) {
            if (sessions.any { it.id == w.serverId && it.readOnly }) return readOnly(w.serverId)
            val r = s.prompt(text, w.serverId, w.provider)
            if (r is ProviderResult.Failed && TerminalServer.isReadOnly(r.error)) {
                sessions = sessions.map { if (it.id == w.serverId) it.copy(readOnly = true) else it }
                return readOnly(w.serverId)
            }
            if (r is ProviderResult.Failed) fail("prompt", r.error)
            return
        }
        val provider = s.agents.getOrNull((agent ?: 1) - 1) ?: s.agents.first()
        when (val r = s.prompt(text, sessionId = null, provider = provider)) {
            is ProviderResult.Failed -> {
                send(TerminalUpdate.NewSessionResult(ok = false))
                fail("new session", r.error)
            }
            is ProviderResult.Ok -> {
                newAgent = null
                val created = r.value
                val glassesId = ids.glasses(created.sessionId)
                refreshSessions(s, AgentSession(created.sessionId, text.take(TITLE_CHARS), created.provider, AgentState.Busy))
                send(TerminalUpdate.NewSessionResult(ok = true))
                send(TerminalUpdate.Sessions(items(), glassesId))
                send(TerminalUpdate.SessionChanged(glassesId))
                watch(s, created.sessionId, created.provider, glassesId, scope)
            }
        }
    }

    /** The server's list, with [created] in it even when the server does not list it yet. */
    private suspend fun refreshSessions(s: TerminalServer, created: AgentSession) {
        val listed = (s.sessions() as? ProviderResult.Ok)?.value ?: sessions
        sessions = if (listed.any { it.id == created.id }) listed else listOf(created) + listed
    }

    private suspend fun reply(query: Int, option: Int) {
        val s = server ?: return
        val w = watched ?: return
        val answer = w.mapper.reply(query, option) ?: return log("terminal: reply to unknown query $query")
        val r = when (answer) {
            is QueryAnswer.Permission -> s.permission(w.serverId, answer.decision, w.provider)
            is QueryAnswer.Questions -> s.answer(w.serverId, answer.answers, w.provider)
            is QueryAnswer.Next -> ProviderResult.Ok(Unit).also { queue.offer(answer.updates) }
        }
        when (r) {
            is ProviderResult.Ok -> if (answer !is QueryAnswer.Next) w.mapper.accepted(query)
            // Still pending: the wearer can answer again once the server is back.
            is ProviderResult.Failed -> fail("reply", r.error)
        }
    }

    private suspend fun interrupt(glassesId: Int) {
        val s = server ?: return
        val serverId = ids.server(glassesId) ?: watched?.serverId ?: return
        val r = s.interrupt(serverId, providerOf(serverId, s))
        if (r is ProviderResult.Failed) fail("interrupt", r.error)
    }

    private suspend fun readOnly(serverId: String) {
        log("terminal: session $serverId is read-only (the server did not start it); not prompted. Start a new session instead")
        send(TerminalUpdate.Error(TerminalError.Fail))
    }

    private suspend fun fail(what: String, e: ProviderError) {
        log("terminal: $what failed: ${e.message}")
        send(TerminalUpdate.Error(errorOf(e)))
    }

    private suspend fun send(u: TerminalUpdate) = queue.offer(listOf(u))

    private fun agents(s: TerminalServer): List<TerminalAgent> = s.agents.mapIndexed { i, p -> TerminalAgent(i + 1, agentName(p)) }

    private fun items(): List<TerminalSessionItem> = sessions.map {
        TerminalSessionItem(ids.glasses(it.id), it.title.ifBlank { UNTITLED }, agentId(it.provider), stateOf(it.state))
    }

    private fun agentId(provider: String): Int {
        val agents = server?.agents.orEmpty()
        // claude-sync is the claude agent driven through a real CLI (api doc §5).
        val i = agents.indexOf(if (provider == "claude-sync") "claude" else provider)
        return if (i < 0) 1 else i + 1
    }

    private fun providerOf(serverId: String, s: TerminalServer): String =
        sessions.firstOrNull { it.id == serverId }?.provider ?: watched?.takeIf { it.serverId == serverId }?.provider ?: s.agents.first()

    private companion object {
        const val TITLE_CHARS = 40
        const val UNTITLED = "Untitled"

        fun agentName(provider: String): String = when (provider) {
            "claude" -> "Claude"
            "claude-sync" -> "Claude (CLI)"
            "codex" -> "Codex"
            else -> provider
        }

        fun stateOf(s: AgentState): TerminalSessionState = when (s) {
            AgentState.Busy -> TerminalSessionState.Thinking
            AgentState.Awaiting -> TerminalSessionState.AwaitUser
            AgentState.Idle, AgentState.Unknown -> TerminalSessionState.Idle
        }

        /** No answer at all means the host is offline; anything the server said is a plain failure. */
        fun errorOf(e: ProviderError): TerminalError = if (e is ProviderError.Network) TerminalError.HostOffline else TerminalError.Fail
    }
}
