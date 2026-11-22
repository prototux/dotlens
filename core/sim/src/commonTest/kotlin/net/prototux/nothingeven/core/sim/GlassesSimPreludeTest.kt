package net.prototux.nothingeven.core.sim

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.link.BdAddr
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class GlassesSimPreludeTest {
    @Test
    fun answersTheFullOfficialPrelude() = runTest {
        val world = SimWorld(backgroundScope, testScheduler.timeSource)
        val glasses = GlassesSim(world)
        val phone = TestPhone(world.central().link(glasses.right.addr))
        phone.connect()

        // G2_BLE_PROTOCOL.md §4, in order, with the official msgIds 14..34.
        phone.send(Req.DEV_SETTINGS_TX, Req.auth(14))
        phone.send(Req.DEV_SETTINGS_REQ, PbWriter().varint(1, 5).varint(2, 15).msg(4, PbWriter().varint(1, 2)))
        phone.send(Req.DEV_SETTINGS_REQ, PbWriter().varint(1, 0x80).varint(2, 16).msg(128, PbWriter().varint(1, 1_765_000_000L).varint(2, -20)))
        phone.send(Req.tx(0x09), PbWriter().varint(1, 1).varint(2, 17).msg(9, PbWriter().varint(1, 1).varint(5, 2)))
        phone.send(Req.tx(0x03), Req.generic(1, 18))
        phone.send(Req.tx(0x0D), Req.generic(1, 19))
        phone.send(Req.tx(0x0C), Req.generic(2, 20))
        phone.send(Req.tx(0x07), Req.generic(10, 21))
        phone.send(Req.tx(0x30), Req.generic(1, 22))
        phone.send(Req.tx(0x10), Req.generic(4, 23))
        val ringMac = byteArrayOf(0x01, 0x03, 0x00, 0x00, 0x00, 0x02) // 02:00:00:00:03:01 reversed
        phone.send(Req.tx(0x91), PbWriter().varint(1, 1).varint(2, 24).msg(3, PbWriter().bytes(1, ringMac).varint(2, 1)))
        phone.send(Req.tx(0x09), Req.generic(2, 25))
        phone.send(Req.tx(0x81), Req.generic(1, 27))
        phone.send(Req.tx(0x20), PbWriter().varint(2, 28))
        phone.send(Req.tx(0x20), Req.generic(1, 29))
        phone.send(Req.tx(0x09), Req.generic(1, 30))
        pushWhitelist(phone)
        phone.send(Req.tx(0x04), PbWriter().varint(1, 1).varint(2, 34).msg(3, PbWriter().varint(1, 1).varint(2, 1).varint(3, 5)))
        delay(1.seconds)

        for ((sid, id) in listOf(0x80 to 14, 0x80 to 15, 0x80 to 16, 0x09 to 17, 0x03 to 18, 0x0D to 19, 0x0C to 20,
            0x07 to 21, 0x30 to 22, 0x10 to 23, 0x91 to 24, 0x09 to 25, 0x81 to 27, 0x20 to 28, 0x20 to 29, 0x09 to 30, 0x04 to 34)) {
            assertEquals(1, phone.repliesTo(sid, id).size, "reply to ${sid.toString(16)}-20 msgId $id")
        }
        assertTrue(phone.received().any { it.service == G2Svc.notify(0x80) }, "80-01 after auth")
        assertTrue(phone.received().any { it.service == G2Svc.notify(0x30) }, "30-01 after the 30-20 step")
        val info = phone.repliesTo(0x09, 25).single().message(4)
        assertEquals(90, info?.int(12))
        assertEquals("2.2.2.208", info?.string(6))
        assertEquals(listOf(0, 1, 2), phone.received(G2Gatt.FILE_NOTIFY).map { it.payload[0].toInt() })

        val view = glasses.view.value
        assertEquals(setOf(Lens.Right), view.authenticated)
        assertEquals(TimeSync(1_765_000_000L, -20), view.timeSync)
        assertEquals(BdAddr.of("02:00:00:00:03:01"), view.ring)
        assertEquals(WHITELIST, view.files[WHITELIST_PATH]?.text())
        assertEquals(true, view.notifications.enabled)
        assertTrue(world.env.log().none { it is SimRecord.Dropped }, "nothing dropped")
        assertFalse(phone.disconnected())
    }

    @Test
    fun leftLensOnlyTakesSyncTraffic() = runTest {
        val world = SimWorld(backgroundScope, testScheduler.timeSource)
        val glasses = GlassesSim(world)
        val left = TestPhone(world.central().link(glasses.left.addr))
        left.connect()
        left.send(Req.DEV_SETTINGS_TX, Req.auth(1))
        left.send(Req.DEV_SETTINGS_TX, Req.syncTrigger(2))
        left.send(Req.HUB, Req.hubLaunch(3))
        delay(1.seconds)

        assertEquals(1, left.repliesTo(0x80, 1).size)
        assertEquals(1, left.repliesTo(0x80, 2).size)
        assertTrue(left.repliesTo(0xE0, 3).isEmpty())
        assertEquals(null, glasses.view.value.hub)
        assertNotNull(world.env.log().filterIsInstance<SimRecord.Dropped>().singleOrNull { it.reason == DropReason.LeftLensIgnores })
    }

    @Test
    fun requestsBeforeAuthAreIgnored() = runTest {
        val world = SimWorld(backgroundScope, testScheduler.timeSource)
        val glasses = GlassesSim(world)
        val phone = TestPhone(world.central().link(glasses.right.addr))
        phone.connect()
        phone.send(Req.tx(0x09), Req.generic(2, 5))
        delay(1.seconds)

        assertTrue(phone.repliesTo(0x09, 5).isEmpty())
        assertTrue(world.env.log().any { it is SimRecord.Dropped && it.reason == DropReason.NotAuthenticated })
    }

    /** §8: metadata (93 B, path at 13), begin, content, end. */
    private suspend fun pushWhitelist(phone: TestPhone) {
        val meta = ByteArray(93).also { m -> WHITELIST_PATH.encodeToByteArray().copyInto(m, 13) }
        phone.send(0xC400, meta, G2Gatt.FILE_WRITE)
        phone.send(0xC400, byteArrayOf(1), G2Gatt.FILE_WRITE)
        phone.send(0xC500, WHITELIST.encodeToByteArray(), G2Gatt.FILE_WRITE)
        phone.send(0xC400, byteArrayOf(2), G2Gatt.FILE_WRITE)
    }

    private companion object {
        const val WHITELIST_PATH = "user/notify_whitelist.json"
        const val WHITELIST = """{"app":{"enable":true,"list":[]}}"""
    }
}
