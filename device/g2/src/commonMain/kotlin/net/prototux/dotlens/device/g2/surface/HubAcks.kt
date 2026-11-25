package net.prototux.nothingeven.device.g2.surface

import g2.evenhub.evenhub_main_msg_ctx
import net.prototux.nothingeven.device.g2.frame.toHex
import net.prototux.nothingeven.device.g2.protocol.Inbound
import net.prototux.nothingeven.device.g2.protocol.ReplyCheck
import net.prototux.nothingeven.device.g2.transport.G2Reply

/** Log text for an EvenHub ack: the raw payload and the status the driver read from it (evenhub diagnosis H2). */
internal object HubAcks {
    fun describe(reply: G2Reply): String = when (reply) {
        is G2Reply.Replied -> {
            val inbound = reply.inbound
            val status = ((inbound as? Inbound.Decoded)?.body as? evenhub_main_msg_ctx)?.StartupResCmd?.ResCmdMsg
            val verdict = ReplyCheck.error(inbound)?.let { "refused: ${it.detail}" } ?: "accepted"
            "reply ${inbound.message.payload.toHex()}, status ${status?.let { "${it.value} $it" } ?: "absent"}, $verdict"
        }
        G2Reply.Written -> "written, no reply expected"
        G2Reply.TimedOut -> "no reply in time"
        is G2Reply.Failed -> "not sent: ${reply.result}"
    }
}
