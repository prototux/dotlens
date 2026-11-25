package net.prototux.nothingeven.device.g2.protocol

import com.squareup.wire.Message
import com.squareup.wire.WireEnum
import net.prototux.nothingeven.device.g2.frame.AaMessage
import net.prototux.nothingeven.device.g2.frame.ProtoPeek

/** A reassembled frame from the glasses, classified by the manifest's dispatch table. */
sealed interface Inbound {
    val message: AaMessage

    /** Field 2 of the payload: the msgId a reply echoes. Null for binary services or when absent. */
    val msgId: Int?

    class Decoded(
        override val message: AaMessage,
        val service: G2Service,
        val command: WireEnum,
        override val msgId: Int?,
        val body: Message<*, *>,
    ) : Inbound

    /** A non-protobuf service (file service acks, OTA). The caller parses [message] itself. */
    class Binary(override val message: AaMessage, val service: G2Service) : Inbound {
        override val msgId: Int? get() = null
    }

    /** The glasses flagged an error in the header (flags bits 1-4); the payload is not usable. */
    class Rejected(override val message: AaMessage, override val msgId: Int?) : Inbound

    /** Unknown service id, unknown command, or a payload the schema cannot decode: for the UnknownLog. */
    class Unknown(
        override val message: AaMessage,
        val command: Int?,
        override val msgId: Int?,
        val reason: String,
    ) : Inbound
}

object G2Decoder {
    fun decode(message: AaMessage): Inbound {
        val service = ServiceTable[message.sid]
            ?: return Inbound.Unknown(message, null, null, "unknown service id ${message.sid}")
        val schema = service.schema ?: return Inbound.Binary(message, service)
        val head = ProtoPeek.head(message.payload)
        if (message.resultCode != 0) return Inbound.Rejected(message, head?.msgId)
        if (head == null) return Inbound.Unknown(message, null, null, "payload is not protobuf")
        // proto3 omits a zero command, so an absent field 1 is command 0.
        val commandValue = head.command ?: 0
        val command = schema.command(commandValue)
            ?: return Inbound.Unknown(message, commandValue, head.msgId, "unknown command $commandValue on ${service.key}")
        val body = try {
            schema.adapter.decode(message.payload)
        } catch (e: Exception) {
            // Untrusted bytes: a schema mismatch (wrong wire type, truncation) is a finding for the log.
            return Inbound.Unknown(message, commandValue, head.msgId, "${service.key} decode failed: ${e.message}")
        }
        return Inbound.Decoded(message, service, command, head.msgId, body)
    }
}
