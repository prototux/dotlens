package net.prototux.nothingeven.core.sim

import g2.dashboard.TemperatureUnit
import g2.dashboard.WeatherType
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.Hand
import net.prototux.nothingeven.core.device.InputSource
import net.prototux.nothingeven.core.device.ShortcutAction
import net.prototux.nothingeven.core.device.ShortcutConfig
import net.prototux.nothingeven.core.device.ShortcutPattern
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.device.g2.protocol.DashboardMessages
import net.prototux.nothingeven.device.g2.protocol.G2MenuApp
import net.prototux.nothingeven.device.g2.protocol.MenuMessages
import net.prototux.nothingeven.device.g2.protocol.NewsMessages
import net.prototux.nothingeven.device.g2.protocol.SettingMessages
import net.prototux.nothingeven.device.g2.input.ShortcutPlan
import net.prototux.nothingeven.device.g2.protocol.StockData
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * The :device:g2 message builders against the sim's hand-written decoding (I13): dashboard widgets and news, the
 * menu, the 2.4.1 settings, and what the glasses push on their own (silent mode, wear, news requests).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GlassesSimNativeAppsTest {
    private class Rig(val world: SimWorld, val glasses: GlassesSim, val phone: TestPhone)

    private suspend fun TestScope.rig(): Rig {
        val world = SimWorld(backgroundScope, testScheduler.timeSource)
        val glasses = GlassesSim(world)
        val phone = TestPhone(world.central().link(glasses.right.addr))
        phone.connect()
        phone.send(Req.DEV_SETTINGS_TX, Req.auth(1))
        return Rig(world, glasses, phone)
    }

    private suspend fun Rig.send(sid: Int, payload: ByteArray) {
        phone.send(Req.tx(sid), payload)
        delay(1.seconds)
    }

    private suspend fun Rig.pushed(sid: Int): List<List<PbField>> =
        phone.received().filter { it.service == G2Svc.notify(sid) }.mapNotNull { PbReader.read(it.payload) }

    // --- dashboard ---------------------------------------------------------------------------------

    @Test
    fun floatWeatherAndStockWithAChartAreShown() = runTest {
        val r = rig()
        r.send(0x01, DashboardMessages.weather(2, 21.5f, TemperatureUnit.TEMP_UNIT_CELSIUS, WeatherType.WEATHER_SUNNY, 1_700_000_000_000, "Sunny"))
        val quote = StockData("AAPL", 203f, 1.5f, name = "Apple", market = "US", previousClose = 200f, intraday = listOf(199f, 201f, 203f))
        r.send(0x01, DashboardMessages.stock(3, 0, 1, quote))

        val d = r.glasses.view.value.dashboard
        assertEquals(DashboardView.Weather(21.5f, 1, 1, 1_700_000_000_000, "Sunny"), d.weather)
        assertEquals(DashboardView.StockItem("AAPL", 203f, 1.5f, "Apple", "US", DashboardMessages.TREND_UP, 200f, listOf(199f, 201f, 203f)), d.stocks[0])
        assertEquals(0, d.rejected)
        assertEquals(listOf(0, 0), listOf(2, 3).map { r.phone.repliesTo(0x01, it).single().message(3)?.int(2) }, "flag SUCCESS")
    }

    @Test
    fun aDoubleStockPriceRejectsThePush() = runTest {
        val r = rig()
        val stock = PbWriter().string(1, "AAPL").double(5, 203.0)
        val widget = PbWriter().varint(1, 1).msg(3, stock)
        val push = PbWriter().varint(1, 2).varint(2, 4).msg(4, PbWriter().varint(1, 1).msg(3, PbWriter().msg(2, PbWriter().msg(2, widget))))
        r.send(0x01, push.toByteArray())
        assertEquals(1, r.glasses.view.value.dashboard.rejected)
        assertEquals(1, r.phone.repliesTo(0x01, 4).single().message(3)?.int(2), "PARAMETER_ERROR")
    }

    @Test
    fun newsIsStoredAndTheFifoReportsWhatItHolds() = runTest {
        val r = rig()
        r.send(0x01, NewsMessages.slotRequest(5))
        assertEquals(null, r.phone.repliesTo(0x01, 5).single().message(10)?.int(1), "hardware test 1: 0, absent")
        r.send(0x01, NewsMessages.article(6, 0, 5, "One", "Src", "Body one", 1_700_000_000_000))
        r.send(0x01, NewsMessages.article(7, 1, 5, "Two", "Src", "Body two", 1_700_000_000_000))
        assertEquals(listOf("One", "Two"), r.glasses.view.value.dashboard.news.values.map { it.title })
        r.send(0x01, NewsMessages.slotRequest(9))
        assertEquals(2, r.phone.repliesTo(0x01, 9).single().message(10)?.int(1))
        assertEquals(0, r.phone.repliesTo(0x01, 7).single().message(12)?.int(5), "stored")

        r.send(0x01, NewsMessages.empty(8))
        assertTrue(r.glasses.view.value.dashboard.news.isEmpty())
    }

    @Test
    fun clearAllWipesTheWidgetsAndTheNews() = runTest {
        val r = rig()
        r.send(0x01, DashboardMessages.schedule(2, 0, 1, "Standup", "10:00", 1_700_000_000, null))
        r.send(0x01, NewsMessages.article(3, 0, 1, "One", "Src", "Body", 1_700_000_000_000))

        r.send(0x01, DashboardMessages.clearAll(4))
        assertEquals(1, r.phone.repliesTo(0x01, 4).size, "cmd 14")
        r.send(0x01, NewsMessages.slotRequest(5))
        assertEquals(null, r.phone.repliesTo(0x01, 5).single().message(10)?.int(1), "still 0 after the clear, as on hardware")
        val d = r.glasses.view.value.dashboard
        assertTrue(d.schedule.isEmpty())
        assertEquals(1, d.clears)
        assertEquals(1, d.newsSlotRequests)
    }

    @Test
    fun theReaderAsksForMoreNews() = runTest {
        val r = rig()
        assertTrue(r.glasses.requestMoreNews())
        delay(1.seconds)
        assertEquals(listOf(11), r.pushed(0x01).map { it.int(1) })
    }

    // --- menu --------------------------------------------------------------------------------------

    @Test
    fun theLauncherDrawsBuiltInsByTheirOwnNames() = runTest {
        val r = rig()
        r.send(0x03, MenuMessages.menu(2, MenuMessages.layout(listOf(G2MenuApp.SilentMode, G2MenuApp.Dashboard))))
        val menu = r.glasses.view.value.menu
        assertEquals(listOf("Silent mode", "Dashboard", "Notifications", "Translate", "Teleprompt"), menu.entries.map { it.label })
        assertEquals(emptyList(), menu.problems)
        assertEquals(1, r.phone.repliesTo(0x03, 2).size)
    }

    @Test
    fun aNamedBuiltInShowsDashesAndAShortListIsFlagged() = runTest {
        val r = rig()
        val named = PbWriter().varint(2, 1).string(3, "AI").varint(4, 7)
        val plain = PbWriter().varint(4, 4)
        r.send(0x03, PbWriter().varint(2, 2).msg(3, PbWriter().varint(1, 2).msg(2, named).msg(2, plain)).toByteArray())
        val menu = r.glasses.view.value.menu
        assertEquals(listOf(MenuService.BROKEN, "Notifications"), menu.entries.map { it.label })
        assertEquals(1, menu.problems.size)
    }

    @Test
    fun silentModeFromTheMenuIsReportedToThePhone() = runTest {
        val r = rig()
        assertFalse(r.glasses.selectSilentMode(), "no silent-mode entry yet")
        r.send(0x03, MenuMessages.menu(2, MenuMessages.layout(listOf(G2MenuApp.SilentMode))))
        assertTrue(r.glasses.selectSilentMode())
        delay(1.seconds)
        assertEquals(true, r.glasses.view.value.settings.silentMode)
        val report = r.pushed(0x09).single()
        assertEquals(3, report.int(1))
        assertEquals(1, report.message(5)?.int(2))
    }

    // --- settings and wear -------------------------------------------------------------------------

    @Test
    fun longPressShortcutsAndTheDominantHandAreApplied() = runTest {
        val r = rig()
        val configs = listOf(
            ShortcutConfig(InputSource.RightTouchpad, ShortcutPattern.LongPress, ShortcutAction.Menu, Hand.Left),
            ShortcutConfig(InputSource.Ring, ShortcutPattern.LongPress, ShortcutAction.EvenAi, Hand.Left),
        )
        r.send(0x09, SettingMessages.shortcuts(2, ShortcutPlan.of(configs)!!.setting))
        r.send(0x09, SettingMessages.dominantHand(3, Hand.Left, BdAddr.of("02:00:00:00:03:01")))
        val v = r.glasses.view.value
        assertEquals(LongPressView(glassesTarget = 2, glassesApp = 2, ringApp = 1, ringWhileDisplayOff = false), v.longPress)
        assertEquals(SettingMessages.HAND_LEFT, v.dominantHand?.hand)
        assertContentEquals(byteArrayOf(0x01, 0x03, 0x00, 0x00, 0x00, 0x02), v.dominantHand?.ringMac)
    }

    @Test
    fun oneofSettingsChangeOnlyTheMemberTheyCarry() = runTest {
        val r = rig()
        r.send(0x09, SettingMessages.headUpSwitch(2, true))
        r.send(0x09, SettingMessages.headUpAngle(3, 30))
        r.send(0x09, SettingMessages.brightnessLevel(4, 42))
        r.send(0x09, SettingMessages.autoBrightness(5, true))
        val s = r.glasses.view.value.settings
        assertEquals(true, s.headUpEnabled, "the angle message carries no switch")
        assertEquals(30, s.headUpAngle)
        assertEquals(42, s.brightness, "the auto switch carries no level")
        assertEquals(true, s.autoBrightness)
    }

    @Test
    fun takingTheGlassesOffIsReported() = runTest {
        val r = rig()
        assertTrue(r.glasses.setWorn(false))
        delay(1.seconds)
        assertFalse(r.glasses.view.value.worn)
        val event = r.pushed(0x10).single().message(5)
        assertEquals(1, event?.int(1), "GLS_WEAR_STATUS")
        assertEquals(null, event?.int(2), "not worn: eventParam 0 is omitted")
    }
}
