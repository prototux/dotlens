package net.prototux.nothingeven.device.g2

import net.prototux.nothingeven.device.g2.frame.AaFrame
import net.prototux.nothingeven.device.g2.frame.AaMessage
import net.prototux.nothingeven.device.g2.frame.ProtoPeek
import net.prototux.nothingeven.device.g2.protocol.G2Decoder
import net.prototux.nothingeven.device.g2.protocol.PbWriter
import net.prototux.nothingeven.device.g2.transport.G2Reply
import net.prototux.nothingeven.device.g2.transport.G2Request
import net.prototux.nothingeven.device.g2.transport.G2Transport
import net.prototux.nothingeven.device.g2.transport.ReplyKey

/** Records what was sent; [respond] scripts the glasses. The default acks everything. */
internal class FakeTransport(var respond: (Sent) -> G2Reply = { ack(it) }) : G2Transport {
    class Sent(val request: G2Request, val msgId: Int, val payload: ByteArray) {
        val command: Int? get() = ProtoPeek.head(payload)?.command ?: 0
        override fun toString(): String = "Sent(sid=${request.sid}, ${request.lens}, cmd=$command)"
    }

    val sent = mutableListOf<Sent>()
    private var nextId = 1

    override suspend fun send(request: G2Request): G2Reply {
        val id = request.fixedMsgId ?: nextId++
        val s = Sent(request, id, request.build(id))
        sent += s
        return respond(s)
    }

    companion object {
        /** What the glasses answer to a request they accept: command and msgId echoed, or a file `[phase, 0]`. */
        fun ack(s: Sent): G2Reply = when (val key = s.request.reply) {
            ReplyKey.None -> G2Reply.Written
            ReplyKey.MsgId -> reply(s.request.sid, PbWriter().varint(1, s.command ?: 0).varint(2, s.msgId).encode())
            is ReplyKey.FilePhase -> reply(s.request.sid, byteArrayOf(key.phase.toByte(), 0))
        }

        fun reply(sid: Int, payload: ByteArray, flags: Int = 0): G2Reply.Replied =
            G2Reply.Replied(G2Decoder.decode(AaMessage(AaFrame.TYPE_RSP, 0, sid, flags, payload)))
    }
}
