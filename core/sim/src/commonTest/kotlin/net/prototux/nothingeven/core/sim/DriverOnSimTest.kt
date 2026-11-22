package net.prototux.nothingeven.core.sim

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlin.test.assertFalse
import kotlin.test.assertNull
import net.prototux.nothingeven.core.device.audio.MicPort
import net.prototux.nothingeven.core.device.audio.Lc3Params
import net.prototux.nothingeven.core.device.audio.Lc3DecoderFactory
import net.prototux.nothingeven.core.device.audio.Lc3Decoder
import net.prototux.nothingeven.core.device.TextPort
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import net.prototux.nothingeven.core.device.NativeApp
import net.prototux.nothingeven.core.device.MenuPort
import net.prototux.nothingeven.core.device.CalendarItem
import net.prototux.nothingeven.core.device.DashboardPort
import net.prototux.nothingeven.core.device.DashboardWidget
import net.prototux.nothingeven.core.device.GlassesEvent
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.Hand
import net.prototux.nothingeven.core.device.Headline
import net.prototux.nothingeven.core.device.InputSource
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.NotificationApp
import net.prototux.nothingeven.core.device.NotificationPort
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.device.PairingStore
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.SettingChange
import net.prototux.nothingeven.core.device.SettingsPort
import net.prototux.nothingeven.core.device.ShortcutAction
import net.prototux.nothingeven.core.device.ShortcutConfig
import net.prototux.nothingeven.core.device.ShortcutPattern
import net.prototux.nothingeven.core.device.StockQuote
import net.prototux.nothingeven.core.device.UnknownFrame
import net.prototux.nothingeven.core.device.UnknownLog
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.core.link.MonotonicClock
import net.prototux.nothingeven.device.g2.G2Driver
import net.prototux.nothingeven.device.g2.G2DriverConfig
import net.prototux.nothingeven.device.g2.ring.RingRegistrationPort
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** The real G2 driver and link engine against the sim, in virtual time: P2's native apps end to end. */
@OptIn(ExperimentalCoroutinesApi::class)
class DriverOnSimTest {
    private class Rig(val world: SimWorld, val glasses: GlassesSim, val driver: G2Driver, val clock: MonotonicClock)

    private suspend fun TestScope.connected(): Rig {
        val world = SimWorld(backgroundScope, testScheduler.timeSource)
        val glasses = GlassesSim(world)
        val clock = MonotonicClock(Instant.fromEpochSeconds(1_700_000_000), testScheduler.timeSource)
        val driver = G2Driver(world.central(), pairing(glasses), NO_UNKNOWN_LOG, G2DriverConfig({ Duration.ZERO }, clock, clock))
        backgroundScope.launch { driver.run() }
        withTimeout(STEP) { driver.status.first { s -> Lens.entries.all { s.links[it] == LinkState.Ready } } }
        return Rig(world, glasses, driver, clock)
    }

    @Test
    fun theGlassesMicStreamsThroughTheDriverOnceAPageIsUp() = runTest {
        val world = SimWorld(backgroundScope, testScheduler.timeSource)
        val glasses = GlassesSim(world)
        val clock = MonotonicClock(Instant.fromEpochSeconds(1_700_000_000), testScheduler.timeSource)
        val silent = Lc3DecoderFactory {
            object : Lc3Decoder {
                override fun decode(frame: ByteArray?, offset: Int, length: Int) = ShortArray(Lc3Params.FRAME_SAMPLES)
                override fun close() = Unit
            }
        }
        val config = G2DriverConfig({ Duration.ZERO }, clock, clock, lc3 = silent)
        val driver = G2Driver(world.central(), pairing(glasses), NO_UNKNOWN_LOG, config)
        assertTrue(MicPort in driver.caps.value.ports)
        backgroundScope.launch { driver.run() }
        withTimeout(STEP) { driver.status.first { s -> Lens.entries.all { s.links[it] == LinkState.Ready } } }
        assertEquals(PortResult.Ok, assertNotNull(driver.port(TextPort)).show("listening"))

        // The link host routes …6402 to the mic (not the AA reassembler); the second lens's copy is dropped.
        val chunks = withTimeout(STEP) { assertNotNull(driver.port(MicPort)).hub.capture().take(4).toList() }
        assertEquals(4, chunks.size)
        assertTrue(chunks.all { it.samples.size == Lc3Params.FRAME_SAMPLES * 5 /* five frames per packet */ })
        withTimeout(STEP) { glasses.firmware.mic.on.first { !it } }
    }

    @Test
    fun withoutADecoderTheDriverHasNoMicPort() = runTest {
        val world = SimWorld(backgroundScope, testScheduler.timeSource)
        val driver = G2Driver(world.central(), pairing(GlassesSim(world)), NO_UNKNOWN_LOG, G2DriverConfig({ Duration.ZERO }))
        assertNull(driver.port(MicPort))
        assertFalse(MicPort in driver.caps.value.ports)
    }

    @Test
    fun aFileTransferAndASettingAtTheSameTimeBothComplete() = runTest {
        // Features run concurrently: the allow-list file transfer and a settings change interleave on the right lens.
        val r = connected()
        val notifications = assertNotNull(r.driver.port(NotificationPort))
        val settings = assertNotNull(r.driver.port(SettingsPort))
        val allow = async { notifications.setAllowed(listOf(NotificationApp("org.example.ci", "CI", enabled = true))) }
        val brightness = async { settings.apply(SettingChange.Brightness(40, auto = false)) }
        assertEquals(PortResult.Ok, brightness.await())
        assertEquals(PortResult.Ok, allow.await())
    }

    @Test
    fun menuDashboardAndSettingsReachTheGlasses() = runTest {
        val r = connected()
        val menu = assertNotNull(r.driver.port(MenuPort))
        assertEquals(PortResult.Ok, menu.setMenu(listOf(NativeApp.Dashboard, NativeApp.SilentMode)))
        assertEquals(listOf(1, 266, 4, 5, 6), r.glasses.view.value.menu.appIds)

        val now = r.clock.now()
        val widgets = listOf(
            DashboardWidget.Weather(21.5, "rain"),
            DashboardWidget.Calendar(listOf(CalendarItem("Standup", now + 1.hours, now + 2.hours))),
            DashboardWidget.Stocks(listOf(StockQuote("AAPL", 203.0, 1.5))),
            DashboardWidget.News(listOf(Headline("One", "Src"), Headline("Two", "Src", "Body"))),
        )
        assertEquals(PortResult.Ok, assertNotNull(r.driver.port(DashboardPort)).push(widgets))
        val d = r.glasses.view.value.dashboard
        assertEquals(21.5f, d.weather?.temperature)
        assertEquals("Standup", d.schedule[0]?.title)
        assertEquals(203f, d.stocks[0]?.price)
        assertEquals(listOf("One", "Two"), d.news.values.map { it.title })
        assertEquals(0, d.rejected)

        val shortcut = ShortcutConfig(InputSource.Ring, ShortcutPattern.LongPress, ShortcutAction.EvenAi, Hand.Right)
        assertEquals(PortResult.Ok, assertNotNull(r.driver.port(SettingsPort)).apply(SettingChange.Shortcuts(listOf(shortcut))))
        assertEquals(1, r.glasses.view.value.longPress?.ringApp)
        assertEquals(1, r.glasses.view.value.dominantHand?.hand)
    }

    @Test
    fun whatTheGlassesReportReachesTheDriver() = runTest {
        val r = connected()
        assertEquals(PortResult.Ok, assertNotNull(r.driver.port(MenuPort)).setMenu(listOf(NativeApp.SilentMode)))
        assertTrue(r.glasses.selectSilentMode())
        val settings = assertNotNull(r.driver.port(SettingsPort)).settings
        withTimeout(STEP) { settings.first { it?.silentMode == true } }

        // Subscribed before the glasses send: the event flow does not replay.
        val wear = backgroundScope.async(start = CoroutineStart.UNDISPATCHED) { r.driver.events.first { it is GlassesEvent.Wear } }
        assertTrue(r.glasses.setWorn(false))
        assertEquals(GlassesEvent.Wear(false), withTimeout(STEP) { wear.await() })
        assertEquals(false, r.driver.status.value.wearing)

        val news = listOf(DashboardWidget.News(listOf(Headline("One", "Src"))))
        assertEquals(PortResult.Ok, assertNotNull(r.driver.port(DashboardPort)).push(news))
        val asked = r.glasses.view.value.dashboard.newsSlotRequests
        assertTrue(r.glasses.requestMoreNews())
        withTimeout(STEP) { r.glasses.view.first { it.dashboard.newsSlotRequests > asked } }
    }

    @Test
    fun aRingRegisteredAtRunTimeReachesTheGlassesAndIsSentAgainAfterAReconnect() = runTest {
        val r = connected()
        val ring = BdAddr.of("02:00:00:00:03:01")
        assertEquals(PortResult.Ok, assertNotNull(r.driver.port(RingRegistrationPort)).register(ring))
        assertEquals(ring, r.glasses.view.value.ring)

        val from = r.world.env.now()
        r.world.faults.dropLink(r.glasses.right)
        withTimeout(STEP) { r.driver.status.first { it.links[Lens.Right] != LinkState.Ready } }
        withTimeout(STEP) { r.driver.status.first { it.links[Lens.Right] == LinkState.Ready } }
        val resent = r.world.env.log().filterIsInstance<SimRecord.Received>().count {
            it.at > from && it.peer == r.glasses.right.addr &&
                G2Svc.sid(it.service) == G2Svc.DEV_SETTINGS && it.command == RING_CONNECT_INFO_CMD
        }
        assertEquals(1, resent, "the run-time ring is re-sent by the init sequence's ring step")
    }

    @Test
    fun nativeModeKeepsTheEvenHubSessionAliveWithoutWaitingForAcks() = runTest {
        // PROTOCOL_NATIVE.md §2.2: without `e0-20` the firmware refuses SID 0x01 dashboard pushes (decision I31).
        val r = connected()
        r.world.faults.wedgeKeepaliveAcks(r.glasses)
        val from = r.world.env.now()
        delay(KEEPALIVE_WINDOW)
        val right = r.world.env.log().filterIsInstance<SimRecord.Received>()
            .filter { it.at > from && it.peer == r.glasses.right.addr }
        val keepalives = right.count { G2Svc.sid(it.service) == G2Svc.EVENHUB && it.command == HubService.CMD_KEEPALIVE }
        assertTrue(keepalives >= KEEPALIVE_WINDOW.inWholeSeconds / 5 - 1, "e0-20 every 5 s, got $keepalives")
        // Unacked: the wedged acks must not make the watchdog probe (the Native probe is a time sync).
        assertTrue(right.none { G2Svc.sid(it.service) == G2Svc.DEV_SETTINGS && it.command == TIME_SYNC_CMD }, "no probe")
        assertTrue(Lens.entries.all { r.driver.status.value.links[it] == LinkState.Ready })
    }

    private fun pairing(glasses: GlassesSim) = object : PairingStore {
        private val p = Pairing(
            GlassesModel.G2,
            mapOf(Lens.Left to glasses.left.addr, Lens.Right to glasses.right.addr),
            pairedAt = Instant.fromEpochSeconds(1_700_000_000),
        )

        override suspend fun load(): Pairing = p
        override suspend fun save(pairing: Pairing) = Unit
        override suspend fun clear() = Unit
    }

    private companion object {
        /** Virtual time; generous because the engine paces init and ack-gated frames. */
        val STEP = 60.seconds

        /** Longer than the watchdog's 6 bad ticks of 3 s plus the 5 s request timeout. */
        val KEEPALIVE_WINDOW = 60.seconds
        const val TIME_SYNC_CMD = 128 // eDevCfgCommandId.TIME_SYNC
        const val RING_CONNECT_INFO_CMD = 6 // eDevCfgCommandId.RING_CONNECT_INFO

        val NO_UNKNOWN_LOG = object : UnknownLog {
            override suspend fun record(frame: UnknownFrame) = Unit
        }
    }
}
