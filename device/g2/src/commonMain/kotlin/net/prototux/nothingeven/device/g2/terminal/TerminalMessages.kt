package net.prototux.nothingeven.device.g2.terminal

import g2.terminal.TerminalAsrResult
import g2.terminal.TerminalClose
import g2.terminal.TerminalCommandId
import g2.terminal.TerminalContentSync
import g2.terminal.TerminalContentSyncPhase
import g2.terminal.TerminalContentUpsert
import g2.terminal.TerminalDataPackage
import g2.terminal.TerminalErrorCode
import g2.terminal.TerminalErrorMsg
import g2.terminal.TerminalHeartBeat
import g2.terminal.TerminalNewSessionStart
import g2.terminal.TerminalOpenContext
import g2.terminal.TerminalOperationResult
import g2.terminal.TerminalOperationResultCode
import g2.terminal.TerminalQuery
import g2.terminal.TerminalQueryOption
import g2.terminal.TerminalSessionChange
import g2.terminal.TerminalSessionList
import g2.terminal.TerminalSessionListItem
import g2.terminal.TerminalSessionStateUpdate
import g2.terminal.TerminalThinkingWordSync
import net.prototux.nothingeven.core.device.terminal.TerminalContentKind
import net.prototux.nothingeven.core.device.terminal.TerminalError
import net.prototux.nothingeven.core.device.terminal.TerminalSessionItem
import net.prototux.nothingeven.core.device.terminal.TerminalSessionState
import net.prototux.nothingeven.core.device.terminal.TerminalUpdate
import okio.ByteString.Companion.encodeUtf8
import g2.terminal.TerminalAgent as WireAgent
import g2.terminal.TerminalContentKind as WireKind
import g2.terminal.TerminalSessionState as WireState

/**
 * Phone -> glasses Terminal messages (SID 48, `terminal.proto` 2.4.1). Which command carries which update is
 * read from the schema's names (commands 1-13 are the phone's, 161-174 the glasses') and
 * `docs/specs/even-terminal-api.md` §6; every mapping here is inferred, none is verified on hardware.
 */
internal object TerminalMessages {
    /**
     * Query option ids on the wire are the option's index + 1: proto3 drops a 0, and an option id 0 would read
     * as "no option". Ours, unverified on hardware.
     */
    const val FIRST_OPTION_ID = 1

    fun encode(msgId: Int, u: TerminalUpdate): ByteArray = pkg(u).copy(magicRandom = msgId).encode()

    private fun pkg(u: TerminalUpdate): TerminalDataPackage = when (u) {
        is TerminalUpdate.Open -> TerminalDataPackage(
            commandId = TerminalCommandId.TERMINAL_OPEN,
            open_ = TerminalOpenContext(
                agents = u.agents.map { WireAgent(agentId = it.id, displayName = it.name.encodeUtf8()) },
                sessionList = sessionList(u.sessions, u.current),
            ),
        )
        is TerminalUpdate.Close -> TerminalDataPackage(commandId = TerminalCommandId.TERMINAL_CLOSE, close = TerminalClose(errCode = code(u.error)))
        is TerminalUpdate.Sessions ->
            TerminalDataPackage(commandId = TerminalCommandId.TERMINAL_SESSION_LIST_UPDATE, sessionListUpdate = sessionList(u.sessions, u.current))
        is TerminalUpdate.State -> TerminalDataPackage(
            commandId = TerminalCommandId.TERMINAL_SESSION_STATE_UPDATE,
            sessionStateUpdate = TerminalSessionStateUpdate(sessionId = u.session, state = state(u.state)),
        )
        is TerminalUpdate.Upsert -> TerminalDataPackage(
            commandId = TerminalCommandId.TERMINAL_CONTENT_UPSERT,
            contentUpsert = TerminalContentUpsert(sessionId = u.session, contentId = u.content, kind = kind(u.kind), text = u.text.encodeUtf8()),
        )
        is TerminalUpdate.Sync -> TerminalDataPackage(
            commandId = TerminalCommandId.TERMINAL_CONTENT_SYNC,
            contentSync = TerminalContentSync(
                sessionId = u.session,
                phase = if (u.begin) TerminalContentSyncPhase.CONTENT_SYNC_PHASE_BEGIN else TerminalContentSyncPhase.CONTENT_SYNC_PHASE_END,
            ),
        )
        is TerminalUpdate.Query -> TerminalDataPackage(
            commandId = TerminalCommandId.TERMINAL_QUERY,
            query = TerminalQuery(
                queryId = u.query,
                question = u.question.encodeUtf8(),
                options = u.options.mapIndexed { i, text -> TerminalQueryOption(optionId = i + FIRST_OPTION_ID, optionText = text.encodeUtf8()) },
                sessionId = u.session,
            ),
        )
        // 174 sits in the glasses' range of commands; even-terminal-api.md §6 maps think_start onto it. Inferred.
        is TerminalUpdate.ThinkingWord -> TerminalDataPackage(
            commandId = TerminalCommandId.TERMINAL_THINKING_WORD_SYNC,
            thinkingWordSync = TerminalThinkingWordSync(sessionId = u.session, text = u.word.encodeUtf8()),
        )
        is TerminalUpdate.Asr -> TerminalDataPackage(
            commandId = TerminalCommandId.TERMINAL_ASR_RESULT,
            asrResult = TerminalAsrResult(text = u.text.encodeUtf8(), sentenceFinal = flag(u.sentenceFinal), allFinal = flag(u.allFinal)),
        )
        is TerminalUpdate.Error -> TerminalDataPackage(commandId = TerminalCommandId.TERMINAL_ERROR_MSG, errorMsg = TerminalErrorMsg(errCode = code(u.error)))
        is TerminalUpdate.SwitchResult ->
            TerminalDataPackage(commandId = TerminalCommandId.TERMINAL_SESSION_SWITCH_RESULT, sessionSwitchResult = result(u.ok))
        is TerminalUpdate.SessionChanged ->
            TerminalDataPackage(commandId = TerminalCommandId.TERMINAL_SESSION_CHANGE, sessionChange = TerminalSessionChange(sessionId = u.session))
        is TerminalUpdate.NewSessionStart ->
            TerminalDataPackage(commandId = TerminalCommandId.TERMINAL_NEW_SESSION_START, newSessionStart = TerminalNewSessionStart(agentId = u.agent))
        is TerminalUpdate.NewSessionResult ->
            TerminalDataPackage(commandId = TerminalCommandId.TERMINAL_NEW_SESSION_RESULT, newSessionResult = result(u.ok))
    }

    /** `heartbeat_command` of SID 48 in `proto/g2/manifest.toml`. */
    fun heartbeat(msgId: Int): ByteArray =
        TerminalDataPackage(commandId = TerminalCommandId.TERMINAL_HEART_BEAT, magicRandom = msgId, heartBeat = TerminalHeartBeat()).encode()

    fun state(s: TerminalSessionState): WireState = when (s) {
        TerminalSessionState.Idle -> WireState.SESSION_STATE_IDLE
        TerminalSessionState.Thinking -> WireState.SESSION_STATE_THINKING
        TerminalSessionState.Tool -> WireState.SESSION_STATE_TOOL
        TerminalSessionState.Responding -> WireState.SESSION_STATE_RESPONDING
        TerminalSessionState.AwaitUser -> WireState.SESSION_STATE_AWAIT_USER
    }

    fun kind(k: TerminalContentKind): WireKind = when (k) {
        TerminalContentKind.UserInput -> WireKind.CONTENT_KIND_USER_INPUT
        TerminalContentKind.AgentResult -> WireKind.CONTENT_KIND_AGENT_RESULT
        TerminalContentKind.ToolActivity -> WireKind.CONTENT_KIND_TOOL_ACTIVITY
        TerminalContentKind.Query -> WireKind.CONTENT_KIND_QUERY
        TerminalContentKind.Answer -> WireKind.CONTENT_KIND_ANSWER
    }

    fun code(e: TerminalError?): TerminalErrorCode = when (e) {
        null -> TerminalErrorCode.TERMINAL_SUCCESS
        TerminalError.Fail -> TerminalErrorCode.TERMINAL_ERR_FAIL
        TerminalError.AsrFailed -> TerminalErrorCode.TERMINAL_ERR_ASR_FAILED
        TerminalError.NoHost -> TerminalErrorCode.TERMINAL_ERR_NO_HOST
        TerminalError.HostOffline -> TerminalErrorCode.TERMINAL_ERR_HOST_OFFLINE
    }

    private fun sessionList(items: List<TerminalSessionItem>, current: Int) = TerminalSessionList(
        currentSessionId = current,
        sessions = items.map {
            TerminalSessionListItem(sessionId = it.id, title = it.title.encodeUtf8(), agentId = it.agent, state = state(it.state))
        },
    )

    private fun result(ok: Boolean) = TerminalOperationResult(
        result = if (ok) TerminalOperationResultCode.OPERATION_RESULT_SUCCESS else TerminalOperationResultCode.OPERATION_RESULT_FAILED,
    )

    private fun flag(b: Boolean): Int = if (b) 1 else 0
}
