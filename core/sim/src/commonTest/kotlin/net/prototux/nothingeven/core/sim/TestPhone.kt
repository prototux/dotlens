package net.prototux.nothingeven.core.sim

import net.prototux.nothingeven.core.link.CharId
import net.prototux.nothingeven.core.link.ConnectOpts
import net.prototux.nothingeven.core.link.ConnectResult
import net.prototux.nothingeven.core.link.GattEvent
import net.prototux.nothingeven.core.link.WriteMode
import net.prototux.nothingeven.core.link.WriteStatus
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.fail

/** A bare phone for sim tests: frames requests with the :device:g2 codec and reads back replies. */
internal class TestPhone(private val link: SimGattLink) {
    private var seq = 0

    suspend fun connect(mtu: Int = 247) {
        val r = link.connect(ConnectOpts(attempts = 1, notify = setOf(G2Gatt.NOTIFY, G2Gatt.FILE_NOTIFY)))
        assertIs<ConnectResult.Connected>(r)
        assertEquals(mtu, link.requestMtu(mtu))
    }

    /** Sends one message; every packet must be accepted by the link. */
    suspend fun send(service: Int, payload: ByteArray, ch: CharId = G2Gatt.WRITE) {
        for (packet in SimWire.command(service, payload, seq)) {
            val status = link.write(ch, packet, WriteMode.WithoutResponse)
            if (status != WriteStatus.Ok) fail("write to ${service.toString(16)} failed: $status")
        }
        seq = (seq + 1) and 0xFF
    }

    suspend fun send(service: Int, body: PbWriter, ch: CharId = G2Gatt.WRITE) = send(service, body.toByteArray(), ch)

    /** Every complete frame the glasses sent on [ch], decoded fresh from the link history. */
    suspend fun received(ch: CharId = G2Gatt.NOTIFY): List<AaMessage> {
        val deframer = SimDeframer()
        return link.history().filterIsInstance<GattEvent.Notify>().filter { it.ch == ch }.mapNotNull { deframer.feed(it.bytes) }
    }

    /** Replies on `<sid>-00` whose f2 echoes [msgId]. */
    suspend fun repliesTo(sid: Int, msgId: Int): List<List<PbField>> =
        received().filter { it.service == G2Svc.reply(sid) }.mapNotNull { PbReader.read(it.payload) }
            .filter { it.varint(2) == msgId.toLong() }

    suspend fun disconnected(): Boolean = link.history().any { it is GattEvent.Disconnected }
}

/** Phone-side request bodies, layouts from v1 `SystemMsgs.kt` / `V2.kt` and `G2_BLE_PROTOCOL.md` §4-§5. */
internal object Req {
    const val DEV_SETTINGS_TX = 0x8000 // §4: auth and keepalive go out as `80-00`
    const val DEV_SETTINGS_REQ = 0x8020
    const val HUB = 0xE020

    fun tx(sid: Int) = (sid shl 8) or 0x20

    fun auth(id: Int) = PbWriter().varint(1, 4).varint(2, id).msg(3, PbWriter().varint(1, 1).varint(2, 4))

    fun syncTrigger(id: Int) = PbWriter().varint(1, 14).varint(2, id).bytes(13, ByteArray(0))

    fun hubKeepalive(id: Int) = PbWriter().varint(1, 12).varint(2, id).bytes(14, ByteArray(0))

    fun generic(type: Int, id: Int) = PbWriter().varint(1, type).varint(2, id)

    /** A launch with one text container (id 1, "nav", event capture) and token 10000 (§4.1). */
    fun hubLaunch(id: Int, text: String = "hello") = PbWriter().varint(2, id).msg(
        3,
        PbWriter().varint(1, 1)
            .msg(3, PbWriter().varint(3, 576).varint(4, 288).varint(9, 1).string(10, "nav").varint(11, 1).string(12, text))
            .varint(5, 10000),
    )

    fun hubText(id: Int, text: String, container: Int = 1) =
        PbWriter().varint(1, 5).varint(2, id).msg(9, PbWriter().varint(1, container).string(2, "nav").string(5, text))
}
