package net.prototux.nothingeven.device.g2.conversate

import g2.conversate.ConversateCommResp
import g2.conversate.ConversateCommandId
import g2.conversate.ConversateCtrlCmd
import g2.conversate.ConversateDataPackage
import g2.conversate.ConversateErrorCode
import net.prototux.nothingeven.core.device.conversate.ConversateRequest
import kotlin.time.Duration.Companion.milliseconds

/**
 * Glasses -> phone Conversate notifies (`PROTOCOL_NATIVE.md` §5: PREP_NOTE_LIST_REQUEST, PREP_NOTE_SELECT,
 * STATUS_NOTIFY, COMM_RESP, TAG_TRACKING_DATA; 2.4.1 adds the interface and language switches and END_SESSION).
 * Firmware 2.0.x used fields one lower (§5 "version drift"); that layout is not decoded.
 */
internal object ConversateInbound {
    /** Null for frames that ask nothing of the phone (heartbeats, a successful COMM_RESP). */
    fun request(p: ConversateDataPackage): ConversateRequest? = when (p.commandId) {
        ConversateCommandId.CONVERSATE_PREP_NOTE_LIST_REQUEST -> ConversateRequest.PrepNotesWanted
        ConversateCommandId.CONVERSATE_PREP_NOTE_SELECT -> p.prepNoteSelect?.let {
            if (it.isSkip != 0 || it.selectId == 0) ConversateRequest.NoteSkipped else ConversateRequest.NoteSelected(it.selectId)
        }
        ConversateCommandId.CONVERSATE_STATUS_NOTIFY -> p.statusNotify?.let {
            when (it.cmd) {
                ConversateCtrlCmd.START -> ConversateRequest.Started
                ConversateCtrlCmd.CLOSE -> ConversateRequest.Closed
                ConversateCtrlCmd.PAUSE -> ConversateRequest.Paused
                ConversateCtrlCmd.RESUME -> ConversateRequest.Resumed
                ConversateCtrlCmd.CMD_NONE, ConversateCtrlCmd.CONFIG -> null
            }
        }
        ConversateCommandId.CONVERSATE_COMM_RESP -> p.commResp?.let(::refusal)?.let { ConversateRequest.Refused(it) }
        ConversateCommandId.CONVERSATE_TAG_TRACKING_DATA -> p.tagTrackingData?.let {
            ConversateRequest.CueViewed(it.tagId, it.durationTimeMs.toLong().milliseconds, it.openType, it.closeType)
        }
        ConversateCommandId.CONVERSATE_OS_REQUEST_INTERFACE_SWITCH -> p.interfaceSwitchReq?.let {
            ConversateRequest.SwitchInterface(captions = it.transcribe != 0, cues = it.aiCue != 0)
        }
        ConversateCommandId.CONVERSATE_OS_REQUEST_LANG_SWITCH -> p.langSwitchReq?.let { ConversateRequest.SwitchLanguage(it.langKey.utf8()) }
        ConversateCommandId.CONVERSATE_OS_REQUEST_END_SESSION -> ConversateRequest.EndRequested
        else -> null
    }

    /** True for what only 2.4.1 firmware sends. */
    fun isV241(p: ConversateDataPackage): Boolean = p.commandId in V241_ONLY

    /**
     * The refusal code of a COMM_RESP, null when it reports success. A code the 2.4.1 enum does not know (the
     * firmware's DUPLICATE_PACKET 13, `PROTOCOL_NATIVE.md` §0.2) decodes as the default and lands in the
     * message's unknown fields: that is a refusal with an unknown code.
     */
    fun refusal(r: ConversateCommResp): Int? = when {
        r.errCode != ConversateErrorCode.CONVERSATE_SUCCESS -> r.errCode.value
        r.unknownFields.size > 0 -> UNKNOWN_CODE
        else -> null
    }

    /** Stands for a code outside `ConversateErrorCode`. */
    const val UNKNOWN_CODE = -1

    private val V241_ONLY = setOf(
        ConversateCommandId.CONVERSATE_OS_REQUEST_INTERFACE_SWITCH,
        ConversateCommandId.CONVERSATE_OS_REQUEST_LANG_SWITCH,
        ConversateCommandId.CONVERSATE_OS_REQUEST_END_SESSION,
    )
}
