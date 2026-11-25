package net.prototux.nothingeven.device.g2

import g2.evenhub.EvenHub_Cmd_List
import g2.evenhub.OsEventTypeList
import g2.evenhub.SendDeviceEvent
import g2.evenhub.Sys_ItemEvent
import g2.evenhub.evenhub_main_msg_ctx
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.ForwardedInput
import net.prototux.nothingeven.core.device.GlassesEvent
import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.UnknownFrame
import net.prototux.nothingeven.core.device.UnknownLog
import net.prototux.nothingeven.core.link.LinkMode
import net.prototux.nothingeven.device.g2.events.InboundRouter
import net.prototux.nothingeven.device.g2.frame.AaFrame
import net.prototux.nothingeven.device.g2.frame.AaMessage
import net.prototux.nothingeven.device.g2.frame.Reassembler
import net.prototux.nothingeven.device.g2.frame.Reassembly
import net.prototux.nothingeven.device.g2.frame.hexToBytes
import net.prototux.nothingeven.device.g2.ports.G2DashboardPort
import net.prototux.nothingeven.device.g2.ports.G2SettingsPort
import net.prototux.nothingeven.device.g2.ports.G2TextPort
import net.prototux.nothingeven.device.g2.protocol.G2Decoder
import net.prototux.nothingeven.device.g2.protocol.ServiceTable

class InboundRouterTest {
    private var now = Instant.fromEpochSeconds(1_700_000_000)
    private val clock = object : Clock {
        override fun now() = this@InboundRouterTest.now
    }
    private val status = MutableStateFlow(GlassesStatus())
    private val transport = FakeTransport()
    private val settings = G2SettingsPort(transport, Duration.INFINITE)
    private val modes = mutableListOf<LinkMode>()
    private val text = G2TextPort(transport, Duration.INFINITE) {}
    private val events = mutableListOf<GlassesEvent>()
    private val unknown = mutableListOf<UnknownFrame>()
    private val logs = mutableListOf<String>()
    private val router = InboundRouter(
        status = status,
        settings = settings,
        text = text,
        dashboard = G2DashboardPort(transport, clock, { 0.hours }, Duration.INFINITE),
        unknownLog = object : UnknownLog {
            override suspend fun record(frame: UnknownFrame) {
                unknown += frame
            }
        },
        emit = { events += it },
        setMode = { modes += it },
        wallClock = clock,
        monotonic = clock,
        log = { logs += it },
    )

    private suspend fun feed(sid: Int, payload: ByteArray, flags: Int = AaFrame.FLAG_NOTIFY) =
        router.route(Lens.Right, G2Decoder.decode(AaMessage(AaFrame.TYPE_RSP, 0, sid, flags, payload)))

    private fun sysEvent(type: OsEventTypeList) = evenhub_main_msg_ctx(
        Cmd = EvenHub_Cmd_List.OS_NOITY_EVENT_TO_APP_PACKET,
        DevEvent = SendDeviceEvent(SysEvent = Sys_ItemEvent(EventType = type)),
    ).encode()

    @Test
    fun deviceInfoUpdatesStatusAndSettings() = runTest {
        // v1 test_real_devinfo_packet, the golden vector g2_setting.device_info.
        val frame = "aa12532b010109010802100222230801102318062a08322e302e372e31363208322e302e372e3136401e500160649001019d86"
        val message = assertIs<Reassembly.Complete>(Reassembler().feed(frame.hexToBytes())).message
        router.route(Lens.Right, G2Decoder.decode(message))
        assertEquals(mapOf(Lens.Right to 100), status.value.battery)
        assertEquals(mapOf(Lens.Left to "2.0.7.16", Lens.Right to "2.0.7.16"), status.value.firmware)
        assertEquals(30, settings.settings.value?.headUpAngle)
    }

    @Test
    fun unknownFramesAreLoggedAndEmitted() = runTest {
        status.value = GlassesStatus(firmware = mapOf(Lens.Right to "2.2.6.10"))
        feed(0x42, "0801".hexToBytes())
        val logged = unknown.single()
        assertEquals(0x42, logged.channel)
        assertEquals("2.2.6.10", logged.firmware)
        assertEquals(GlassesEvent.Unknown(0x42, null, "0801".hexToBytes()), events.single())
    }

    @Test
    fun duplicateGestureFromTheOtherLensIsDropped() = runTest {
        feed(ServiceTable.EVENHUB, sysEvent(OsEventTypeList.DOUBLE_CLICK_EVENT))
        now += 100.milliseconds
        feed(ServiceTable.EVENHUB, sysEvent(OsEventTypeList.DOUBLE_CLICK_EVENT))
        now += 400.milliseconds
        feed(ServiceTable.EVENHUB, sysEvent(OsEventTypeList.DOUBLE_CLICK_EVENT))
        assertEquals(listOf<GlassesEvent>(ForwardedInput.DoubleClick, ForwardedInput.DoubleClick), events)
    }

    @Test
    fun syncInfoAnnouncementsNeverCloseThePage() = runTest {
        // Hardware test 1: Pong froze after its first frame because each 0d-01 closed the page (I112). These are
        // the payloads seen on stock firmware (G2CC PROBE_V2_LOG_EXCERPT; PROTOCOL_NATIVE.md §11).
        text.show("hi")
        for (hex in listOf("08011a00", "08011a020801", "08011a0408011003", "08011a0308fe1f")) {
            feed(ServiceTable.SYNC_INFO, hex.hexToBytes())
        }
        assertEquals(true, text.pageUp)
        assertTrue(LinkMode.Native !in modes)
        val lines = logs.filter { "sync_info" in it }
        assertEquals(4, lines.size)
        assertTrue("08011a00 (bg absent, fg absent)" in lines[0], lines[0])
        assertTrue("08011a020801 (bg 1, fg absent)" in lines[1], lines[1])
        assertTrue("(bg 1, fg 3)" in lines[2], lines[2])
        assertTrue("(bg 4094, fg absent)" in lines[3], lines[3])
    }

    @Test
    fun abnormalExitEndsThePageLikeSystemExitAndBothSayWhy() = runTest {
        text.show("hi")
        feed(ServiceTable.EVENHUB, sysEventCode(6))
        assertEquals(false, text.pageUp)
        assertEquals(listOf(LinkMode.Native), modes)
        assertTrue(logs.any { "page closed by the glasses (ABNORMAL_EXIT)" in it }, "$logs")
        text.show("again")
        feed(ServiceTable.EVENHUB, sysEvent(OsEventTypeList.SYSTEM_EXIT_EVENT))
        assertTrue(logs.any { "page closed by the glasses (SYSTEM_EXIT)" in it }, "$logs")
    }

    /** A system event with a raw OsEventTypeList code. */
    private fun sysEventCode(code: Int) = evenhub_main_msg_ctx(
        Cmd = EvenHub_Cmd_List.OS_NOITY_EVENT_TO_APP_PACKET,
        DevEvent = SendDeviceEvent(SysEvent = Sys_ItemEvent(EventType = OsEventTypeList.fromValue(code)!!)),
    ).encode()

    @Test
    fun systemExitClosesThePage() = runTest {
        text.show("hi")
        feed(ServiceTable.EVENHUB, sysEvent(OsEventTypeList.SYSTEM_EXIT_EVENT))
        assertEquals(listOf<GlassesEvent>(ForwardedInput.SystemExit), events)
        assertEquals(false, text.pageUp)
        assertEquals(listOf(LinkMode.Native), modes)
    }
}
