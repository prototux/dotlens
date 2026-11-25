package net.prototux.nothingeven.device.g2.terminal

import g2.terminal.TerminalDataPackage
import g2.terminal.TerminalDisplayStateNotify
import g2.terminal.TerminalOverlayKind
import g2.terminal.TerminalVoiceCmd
import net.prototux.nothingeven.core.device.terminal.TerminalDisplay
import net.prototux.nothingeven.core.device.terminal.TerminalOverlay
import net.prototux.nothingeven.core.device.terminal.TerminalRequest
import net.prototux.nothingeven.core.device.terminal.TerminalVoice

/**
 * Glasses -> phone Terminal notifies (`30-01`, commands 161-174 of `terminal.proto` 2.4.1). The payload, not the
 * command id, decides: the schema pairs each command with one oneof member. Inferred, unverified on hardware.
 */
internal object TerminalInbound {
    /** Null for frames that are not requests (echoes, heartbeats, COMM_RESP, the phone's own commands). */
    fun request(p: TerminalDataPackage): TerminalRequest? {
        p.startRequest?.let { return TerminalRequest.Start }
        p.exitNotify?.let { return TerminalRequest.Exit }
        p.voiceInput?.let { v -> return voice(v.cmd)?.let(TerminalRequest::Voice) }
        p.queryReply?.let { r ->
            val option = r.optionId - TerminalMessages.FIRST_OPTION_ID
            return if (option < 0) null else TerminalRequest.QueryReply(r.queryId, option)
        }
        p.agentInterrupt?.let { return TerminalRequest.Interrupt(it.sessionId) }
        p.sessionSwitchRequest?.let { return TerminalRequest.SwitchSession(it.sessionId, it.fromNotification) }
        p.newSessionRequest?.let { return TerminalRequest.NewSession(it.agentId) }
        p.newSessionCancel?.let { return TerminalRequest.CancelNewSession }
        p.displayStateNotify?.let { return TerminalRequest.Display(display(it.state), it.sessionId, overlay(it.overlay)) }
        p.listFocus?.let { return TerminalRequest.Other("list focus ${it.focusedIndex}") }
        p.overlayFocus?.let { return TerminalRequest.Other("overlay ${it.overlay} focus ${it.focusedIndex}") }
        p.agentFilterSync?.let { return TerminalRequest.Other("agent filter ${it.agentId}") }
        p.awaitUserDismiss?.let { return TerminalRequest.Other("await-user dismissed in session ${it.sessionId}") }
        p.thinkingWordSync?.let { return TerminalRequest.Other("thinking word shown in session ${it.sessionId}") }
        return null
    }

    private fun voice(c: TerminalVoiceCmd): TerminalVoice? = when (c) {
        TerminalVoiceCmd.VOICE_START -> TerminalVoice.Start
        TerminalVoiceCmd.VOICE_STOP_MANUAL -> TerminalVoice.StopManual
        TerminalVoiceCmd.VOICE_STOP_TIMEOUT -> TerminalVoice.StopTimeout
        TerminalVoiceCmd.VOICE_CONFIRM -> TerminalVoice.Confirm
        TerminalVoiceCmd.VOICE_CANCEL -> TerminalVoice.Cancel
        TerminalVoiceCmd.VOICE_CMD_NONE -> null
    }

    private fun display(s: TerminalDisplayStateNotify): TerminalDisplay = when (s) {
        TerminalDisplayStateNotify.DISPLAY_STATE_NONE -> TerminalDisplay.None
        TerminalDisplayStateNotify.DISPLAY_STATE_OFF -> TerminalDisplay.Off
        TerminalDisplayStateNotify.DISPLAY_STATE_SESSION_LIST -> TerminalDisplay.SessionList
        TerminalDisplayStateNotify.DISPLAY_STATE_SESSION_ACTIVE -> TerminalDisplay.SessionActive
        TerminalDisplayStateNotify.DISPLAY_STATE_NEW_SESSION_PENDING -> TerminalDisplay.NewSessionPending
    }

    private fun overlay(o: TerminalOverlayKind): TerminalOverlay = when (o) {
        TerminalOverlayKind.OVERLAY_NONE -> TerminalOverlay.None
        TerminalOverlayKind.OVERLAY_INTERRUPT_CONFIRM -> TerminalOverlay.InterruptConfirm
        TerminalOverlayKind.OVERLAY_VOICE_INPUT -> TerminalOverlay.VoiceInput
        TerminalOverlayKind.OVERLAY_QUERY -> TerminalOverlay.Query
    }
}
