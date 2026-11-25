package net.prototux.nothingeven.device.g2.audio

import g2.evenhub.AudioCtrCmd
import g2.evenhub.EvenHub_Cmd_List
import g2.evenhub.EvenHub_ErrorCode_List
import g2.evenhub.evenhub_main_msg_ctx
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.device.g2.protocol.Inbound
import net.prototux.nothingeven.device.g2.transport.G2Reply
import net.prototux.nothingeven.device.g2.transport.toPortResult

/**
 * EvenHub microphone control (evenapp v1 `docs/PROTOCOL_V2.md` §6, used by v1 on hardware): `{1:15, 2:msgId,
 * 18:{1:1|0}}` on `e0-20`. v1 wrote the off value as an explicit `08 00`; proto3 omits it, which decodes the same.
 */
object MicMessages {
    /**
     * v1 waits ~0.5 s between off and on when re-arming the mic after a page relaunch, the dashboard or a
     * reconnect (v1 `AppHost.rearmMic`, `audio.mic_rearm_ms`). Unverified on hardware which gap is the minimum.
     */
    val REARM_GAP: Duration = 500.milliseconds

    fun control(msgId: Int, on: Boolean): ByteArray =
        evenhub_main_msg_ctx(
            Cmd = EvenHub_Cmd_List.APP_REQUEST_AUDIO_CTR_PACKET,
            MagicRandom = msgId,
            AudioCtrCommand = AudioCtrCmd(AudoFuncEn = if (on) 1 else 0),
        ).encode()

    /**
     * The reply is assumed to be `OS_RESPONSE_AUDIO_CTR_PACKET` (16) with `AudioResCommand.AudioStat` holding an
     * `EvenHub_ErrorCode_List` value (13 success, 14 failed), by analogy with the other EvenHub responses.
     * Unverified on hardware: v1 only waited for any reply. A reply without that status counts as success.
     */
    fun result(reply: G2Reply): PortResult {
        val body = ((reply as? G2Reply.Replied)?.inbound as? Inbound.Decoded)?.body as? evenhub_main_msg_ctx
        val status = body?.AudioResCommand?.AudioStat
        if (status == EvenHub_ErrorCode_List.APP_REQUEST_AUDIO_CTR_FAILED.value) {
            return PortResult.Rejected(status, "evenhub: microphone control failed")
        }
        return reply.toPortResult()
    }
}
