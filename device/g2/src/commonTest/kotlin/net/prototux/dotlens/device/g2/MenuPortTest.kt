package net.prototux.nothingeven.device.g2

import g2.menu.Menu_Cmd_List
import g2.menu.meun_main_msg_ctx
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.NativeApp
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.link.FramePurpose
import net.prototux.nothingeven.device.g2.link.StepOutcome
import net.prototux.nothingeven.device.g2.ports.G2MenuPort
import net.prototux.nothingeven.device.g2.protocol.G2MenuApp
import net.prototux.nothingeven.device.g2.protocol.MenuMessages
import net.prototux.nothingeven.device.g2.protocol.ServiceTable
import net.prototux.nothingeven.device.g2.transport.G2Reply

class MenuPortTest {
    private fun menu(s: FakeTransport.Sent) = meun_main_msg_ctx.ADAPTER.decode(s.payload)

    @Test
    fun aShortListIsToppedUpWithBuiltInsOnly() = runTest {
        val t = FakeTransport()
        val port = G2MenuPort(t, 1.seconds)
        assertEquals(PortResult.Ok, port.setMenu(listOf(NativeApp.SilentMode, NativeApp.Dashboard, NativeApp.SilentMode)))
        val sent = menu(t.sent.single())
        assertEquals(ServiceTable.MENU, t.sent.single().request.sid)
        assertEquals(Menu_Cmd_List.APP_SEND_MENU_INFO, sent.Cmd)
        val items = sent.sendData!!.item
        assertEquals(listOf(266, 1, 4, 5, 6), items.map { it.itemAppId })
        assertEquals(5, sent.sendData!!.itemTotalNum)
        // A name or icon on a built-in entry shows "---" on the glasses (LIVE).
        assertTrue(items.all { it.itemType == MenuMessages.BUILT_IN && it.itemName.isEmpty() && it.iconNum == 0 })
        assertEquals(listOf(G2MenuApp.SilentMode, G2MenuApp.Dashboard, G2MenuApp.Notifications, G2MenuApp.Translate, G2MenuApp.Teleprompt), port.menu)
    }

    @Test
    fun layoutKeepsOrderAndNeverExceedsTen() {
        val all = G2MenuApp.entries.reversed()
        assertEquals(all, MenuMessages.layout(all + all))
        assertTrue(MenuMessages.layout(all).size in MenuMessages.MIN_ITEMS..MenuMessages.MAX_ITEMS)
        assertEquals(MenuMessages.DEFAULT_ORDER.take(5), MenuMessages.layout(emptyList()))
    }

    @Test
    fun theBuilderRefusesAListOutsideTheFirmwareRange() {
        assertFailsWith<IllegalArgumentException> { MenuMessages.menu(1, listOf(G2MenuApp.Dashboard)) }
    }

    @Test
    fun aMenuTheGlassesDidNotTakeIsNotRemembered() = runTest {
        val port = G2MenuPort(FakeTransport { G2Reply.TimedOut }, 1.seconds)
        assertIs<PortResult.Rejected>(port.setMenu(listOf(NativeApp.EvenAi)))
        assertNull(port.menu)
        assertEquals(StepOutcome.Skipped("no menu set yet"), port.reviveMenu(Lens.Right))
    }

    @Test
    fun reviveResendsTheLastMenuAsAnInitFrame() = runTest {
        val t = FakeTransport()
        val port = G2MenuPort(t, 1.seconds)
        port.setMenu(listOf(NativeApp.Conversate))
        t.sent.clear()
        assertEquals(StepOutcome.Skipped("the menu is driven on the right lens"), port.reviveMenu(Lens.Left))
        assertEquals(StepOutcome.Passed, port.reviveMenu(Lens.Right))
        assertEquals(FramePurpose.Init, t.sent.single().request.purpose)
        assertEquals(listOf(11, 1, 4, 5, 6), menu(t.sent.single()).sendData!!.item.map { it.itemAppId })
    }
}
