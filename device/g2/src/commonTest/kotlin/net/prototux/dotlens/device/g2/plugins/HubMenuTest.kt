package net.prototux.nothingeven.device.g2.plugins

import g2.evenhub.EvenHub_Cmd_List
import g2.evenhub.MenuStartUpEvent
import g2.evenhub.evenhub_main_msg_ctx
import g2.menu.meun_main_msg_ctx
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.GlassesEvent
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.NativeApp
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.plugins.HubMenuEntry
import net.prototux.nothingeven.device.g2.FakeTransport
import net.prototux.nothingeven.device.g2.link.StepOutcome
import net.prototux.nothingeven.device.g2.ports.G2MenuPort
import net.prototux.nothingeven.device.g2.protocol.G2MenuApp
import net.prototux.nothingeven.device.g2.protocol.MenuMessages
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class HubMenuTest {
    private val pong = HubMenuEntry(10500, "Pong input test")

    @Test
    fun hubEntriesFollowTheBuiltInsAndAreKeptWhenTheListIsFull() {
        val all = G2MenuApp.entries
        val layout = HubMenu.layout(all, listOf(pong, HubMenuEntry(10501, "Clock")))
        assertEquals(10, layout.size)
        assertEquals(all.take(8), layout.builtIns)
        assertEquals(listOf(10500, 10501), layout.hub.map { it.token })
    }

    @Test
    fun aShortListIsToppedUpWithBuiltInsCountingTheHubEntries() {
        val layout = HubMenu.layout(listOf(G2MenuApp.EvenAi), listOf(pong))
        assertEquals(listOf(G2MenuApp.EvenAi, G2MenuApp.Dashboard, G2MenuApp.Notifications, G2MenuApp.Translate), layout.builtIns)
        assertEquals(5, layout.size)
    }

    @Test
    fun aHubEntryIsAThirdPartyItemWithAShortNameAndBuiltInsStayBare() {
        val sent = meun_main_msg_ctx.ADAPTER.decode(HubMenu.menu(3, HubMenu.layout(listOf(G2MenuApp.Dashboard), listOf(pong))))
        val items = sent.sendData!!.item
        val hub = items.last()
        assertEquals(HubMenu.HUB_ITEM to 10500, hub.itemType to hub.itemAppId)
        assertEquals("Pong input test", hub.itemName)
        assertEquals(HubMenu.ICON, hub.iconNum)
        assertEquals(items.size, sent.sendData!!.itemTotalNum)
        assertEquals(true, items.dropLast(1).all { it.itemType == MenuMessages.BUILT_IN && it.itemName.isEmpty() && it.iconNum == 0 })
        val long = meun_main_msg_ctx.ADAPTER.decode(HubMenu.menu(3, HubMenu.layout(emptyList(), listOf(HubMenuEntry(1, "A much longer plugin name")))))
        assertEquals(HubMenu.MAX_NAME, long.sendData!!.item.last().itemName.length)
    }

    @Test
    fun withoutHubEntriesTheFrameIsTheBuiltInMenu() {
        val apps = listOf(G2MenuApp.Dashboard, G2MenuApp.EvenAi)
        assertContentEquals(MenuMessages.menu(9, MenuMessages.layout(apps)), HubMenu.menu(9, HubMenu.layout(apps, emptyList())))
    }

    @Test
    fun theMenuPortSendsAndRevivesTheHubEntries() = runTest {
        val t = FakeTransport()
        val port = G2MenuPort(t, 1.seconds)
        assertEquals(PortResult.Ok, port.setMenu(listOf(NativeApp.Dashboard), listOf(pong)))
        assertEquals(10500, meun_main_msg_ctx.ADAPTER.decode(t.sent.last().payload).sendData!!.item.last().itemAppId)
        assertEquals(StepOutcome.Passed, port.reviveMenu(Lens.Right))
        assertEquals(10500, meun_main_msg_ctx.ADAPTER.decode(t.sent.last().payload).sendData!!.item.last().itemAppId)
    }

    @Test
    fun aMenuStartFromBothLensesIsOneEvent() {
        val events = HubMenuEvents(250.milliseconds)
        val start = evenhub_main_msg_ctx(Cmd = EvenHub_Cmd_List.OS_NOTIFY_MENU_STARTUP_PACKET, MenuStartEv = MenuStartUpEvent(widgetId = 10500))
        val t0 = Instant.fromEpochSeconds(1_700_000_000)
        assertEquals(GlassesEvent.HubAppOpened(10500), events.opened(start, t0))
        assertNull(events.opened(start, t0 + 40.milliseconds))
        assertEquals(GlassesEvent.HubAppOpened(10500), events.opened(start, t0 + 2.seconds))
        assertNull(events.opened(evenhub_main_msg_ctx(Cmd = EvenHub_Cmd_List.OS_NOITY_EVENT_TO_APP_PACKET), t0))
    }
}
