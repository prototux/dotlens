package net.prototux.nothingeven.device.g2.transport

import kotlin.time.Duration
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.link.CharId
import net.prototux.nothingeven.core.link.ConnPriority
import net.prototux.nothingeven.core.link.ConnectOpts
import net.prototux.nothingeven.core.link.ConnectResult
import net.prototux.nothingeven.core.link.DisconnectReason
import net.prototux.nothingeven.core.link.GattEvent
import net.prototux.nothingeven.core.link.GattLink
import net.prototux.nothingeven.core.link.PhyPref
import net.prototux.nothingeven.core.link.TuneStatus
import net.prototux.nothingeven.core.link.WriteMode
import net.prototux.nothingeven.core.link.WriteStatus
import net.prototux.nothingeven.device.g2.frame.AaFrame
import net.prototux.nothingeven.device.g2.frame.AaMessage
import net.prototux.nothingeven.device.g2.frame.ProtoPeek
import net.prototux.nothingeven.device.g2.frame.Reassembler
import net.prototux.nothingeven.device.g2.frame.Reassembly
import net.prototux.nothingeven.device.g2.protocol.G2Gatt
import net.prototux.nothingeven.device.g2.protocol.PbWriter

/**
 * One scripted lens behind a [GattLink] for [G2Host] tests: reassembles our writes into [requests] and
 * answers each through [respond]. [calls] logs connect and disconnect in the order they ran.
 */
internal class FakeG2Link(override val addr: BdAddr) : GattLink {
    private val flow = MutableSharedFlow<GattEvent>(extraBufferCapacity = 1024)
    override val events: Flow<GattEvent> = flow

    val calls = mutableListOf<String>()
    val requests = mutableListOf<AaMessage>()
    var respond: (AaMessage) -> List<AaMessage> = { emptyList() }
    var disconnectTakes: Duration = Duration.ZERO
    private val reassembler = Reassembler()
    private var seq = 0

    override suspend fun connect(opts: ConnectOpts): ConnectResult {
        calls += "connect"
        return ConnectResult.Connected(MTU)
    }

    override suspend fun write(ch: CharId, data: ByteArray, mode: WriteMode): WriteStatus {
        val r = reassembler.feed(data)
        if (r is Reassembly.Complete) {
            requests += r.message
            respond(r.message).forEach(::notify)
        }
        return WriteStatus.Ok
    }

    override suspend fun requestMtu(mtu: Int): Int = MTU

    override fun tune(priority: ConnPriority, phy: PhyPref): TuneStatus = TuneStatus.Unsupported

    override suspend fun disconnect() {
        calls += "disconnect"
        delay(disconnectTakes)
        calls += "disconnected"
    }

    /** A frame from the glasses on the main notify characteristic. */
    fun notify(m: AaMessage) {
        for (p in AaFrame.encode(m.sid, m.payload, seq++ and 0xFF, m.flags, AaFrame.TYPE_RSP)) {
            flow.tryEmit(GattEvent.Notify(G2Gatt.MAIN_NOTIFY, p))
        }
    }

    fun drop() = flow.tryEmit(GattEvent.Disconnected(DisconnectReason(8, byLocal = false, "test drop")))

    companion object {
        const val MTU = 247

        /** `{f1, f2}` the way proto3 encodes it: a zero field is not on the wire. */
        fun head(command: Int, msgId: Int?): ByteArray {
            val w = PbWriter()
            if (command != 0) w.varint(1, command)
            if (msgId != null && msgId != 0) w.varint(2, msgId)
            return w.encode()
        }

        /** The glasses' reply to [req]: same service, flags 0x00, command and msgId echoed. */
        fun echo(req: AaMessage): AaMessage {
            val h = ProtoPeek.head(req.payload)
            return AaMessage(AaFrame.TYPE_RSP, 0, req.sid, 0, head(h?.command ?: 0, h?.msgId))
        }
    }
}
