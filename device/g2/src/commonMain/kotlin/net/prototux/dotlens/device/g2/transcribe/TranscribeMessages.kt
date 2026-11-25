package net.prototux.nothingeven.device.g2.transcribe

import g2.transcribe.TranscribeCmd
import g2.transcribe.TranscribeControl
import g2.transcribe.TranscribeDataPackage
import g2.transcribe.TranscribeHeartBeat
import g2.transcribe.TranscribeResult
import g2.transcribe.eTranscribeCommandId
import net.prototux.nothingeven.core.device.TranscribeRequest
import net.prototux.nothingeven.device.g2.evenai.ReplyChunks
import net.prototux.nothingeven.device.g2.frame.ProtoPeek
import net.prototux.nothingeven.device.g2.protocol.Inbound
import net.prototux.nothingeven.device.g2.transport.G2Reply
import okio.ByteString.Companion.encodeUtf8

/**
 * Phone <-> glasses Transcribe messages (SID 10, `transcribe.proto` 2.4.1, evenapp v1 `docs/PROTOCOL_NATIVE.md`
 * §6). Schema-exact only: v1 found no firmware handler for SID 10 and inferred the service is unsupported, so the
 * whole flow (glasses NOTIFY OPEN -> CTRL OPEN -> RESULT partials then `endFlag` -> CLOSE, mirrored on
 * Translate) is unverified on hardware.
 */
internal object TranscribeMessages {
    /** `service_id_def.proto` SID 10, `ServiceTable` key "transcribe". */
    const val SID = 10

    /** Translate's 480 B (v1 `tr_result`); Transcribe's own limit is unknown. */
    const val MAX_TEXT_BYTES = 480

    private const val RESP_FIELD = 6

    fun control(msgId: Int, cmd: TranscribeCmd): ByteArray = TranscribeDataPackage(
        commandId = eTranscribeCommandId.TRANSCRIBE_CTRL,
        magicRandom = msgId,
        ctrl = TranscribeControl(cmd = cmd),
    ).encode()

    fun result(msgId: Int, text: String, final: Boolean): ByteArray = TranscribeDataPackage(
        commandId = eTranscribeCommandId.TRANSCRIBE_RESULT,
        magicRandom = msgId,
        result = TranscribeResult(text = ReplyChunks.truncate(text, MAX_TEXT_BYTES).encodeUtf8(), endFlag = if (final) 1 else 0),
    ).encode()

    fun heartbeat(msgId: Int): ByteArray = TranscribeDataPackage(
        commandId = eTranscribeCommandId.TRANSCRIBE_HEARTBEAT,
        magicRandom = msgId,
        heartbeat = TranscribeHeartBeat(),
    ).encode()

    fun request(p: TranscribeDataPackage): TranscribeRequest? {
        if (p.commandId != eTranscribeCommandId.TRANSCRIBE_NOTIFY) return null
        return when (p.notify?.cmd) {
            TranscribeCmd.OPEN -> TranscribeRequest.Opened
            TranscribeCmd.RESUME -> TranscribeRequest.Resumed
            TranscribeCmd.PAUSE -> TranscribeRequest.Paused
            TranscribeCmd.CLOSE -> TranscribeRequest.Closed
            else -> null
        }
    }

    /** The raw COMM_RESP `eErrorCode` of a reply (0 for success or an echo). */
    fun errorCode(reply: G2Reply): Int? {
        val decoded = (reply as? G2Reply.Replied)?.inbound as? Inbound.Decoded ?: return null
        if ((decoded.body as? TranscribeDataPackage)?.commandId != eTranscribeCommandId.COMM_RESP) return 0
        val resp = ProtoPeek.lengthDelimited(decoded.message.payload, RESP_FIELD) ?: return 0
        return ProtoPeek.topLevelVarints(resp)?.get(1)?.toInt() ?: 0
    }
}
