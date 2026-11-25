package net.prototux.nothingeven.device.g2

import g2.g2_setting.DeviceReceiveInfoFromAPP
import g2.g2_setting.G2SettingPackage
import g2.g2_setting.ShortcutApplicationType
import g2.g2_setting.Shortcut_Glasses_Target
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.Hand
import net.prototux.nothingeven.core.device.InputSource
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.SettingChange
import net.prototux.nothingeven.core.device.ShortcutAction
import net.prototux.nothingeven.core.device.ShortcutConfig
import net.prototux.nothingeven.core.device.ShortcutPattern
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.device.g2.ports.G2SettingsPort
import net.prototux.nothingeven.device.g2.protocol.SettingMessages

class SettingsShortcutTest {
    private val ring = BdAddr.of("C2:00:00:C3:F0:B8")

    private fun info(s: FakeTransport.Sent): DeviceReceiveInfoFromAPP =
        G2SettingPackage.ADAPTER.decode(s.payload).deviceReceiveInfoFromApp!!

    private fun longPress(source: InputSource, action: ShortcutAction, hand: Hand = Hand.Right) =
        ShortcutConfig(source, ShortcutPattern.LongPress, action, hand)

    @Test
    fun longPressShortcutsFollowTheDominantHand() = runTest {
        val t = FakeTransport()
        val port = G2SettingsPort(t, 1.seconds) { ring }
        val configs = listOf(longPress(InputSource.Ring, ShortcutAction.EvenAi), longPress(InputSource.LeftTouchpad, ShortcutAction.Menu))
        assertEquals(PortResult.Ok, port.apply(SettingChange.Shortcuts(configs)))

        val (handMsg, shortcutMsg) = t.sent
        val hand = info(handMsg).appSendDominantHand!!
        assertEquals(SettingMessages.HAND_RIGHT, hand.dominantHand)
        assertContentEquals(byteArrayOf(0xB8.toByte(), 0xF0.toByte(), 0xC3.toByte(), 0x00, 0x00, 0xC2.toByte()), hand.ringMac.toByteArray())

        val shortcut = info(shortcutMsg).appSendShortcutSetting!!
        assertEquals(Shortcut_Glasses_Target.SHORTCUT_GLASSES_LEFT, shortcut.glasses!!.target)
        assertEquals(ShortcutApplicationType.SHORTCUT_APP_MENU, shortcut.glasses!!.application)
        assertEquals(ShortcutApplicationType.SHORTCUT_APP_EVEN_AI, shortcut.ring!!.application)
        assertEquals(false, shortcut.ring!!.displayOffEnable)
        assertEquals(configs, port.settings.value?.shortcuts)
    }

    @Test
    fun anEmptyListResetsBothShortcuts() = runTest {
        val t = FakeTransport()
        assertEquals(PortResult.Ok, G2SettingsPort(t, 1.seconds).apply(SettingChange.Shortcuts(emptyList())))
        val shortcut = info(t.sent.single()).appSendShortcutSetting!!
        assertEquals(Shortcut_Glasses_Target.SHORTCUT_GLASSES_NONE, shortcut.glasses!!.target)
        assertEquals(ShortcutApplicationType.SHORTCUT_APP_NONE, shortcut.glasses!!.application)
        assertEquals(ShortcutApplicationType.SHORTCUT_APP_NONE, shortcut.ring!!.application)
    }

    @Test
    fun aTouchpadSetToNoneHasNoTarget() = runTest {
        val t = FakeTransport()
        G2SettingsPort(t, 1.seconds).apply(SettingChange.Shortcuts(listOf(longPress(InputSource.RightTouchpad, ShortcutAction.None))))
        assertEquals(Shortcut_Glasses_Target.SHORTCUT_GLASSES_NONE, info(t.sent.last()).appSendShortcutSetting!!.glasses!!.target)
    }

    @Test
    fun listsTheFirmwareCannotExpressAreUnsupported() = runTest {
        val t = FakeTransport()
        val port = G2SettingsPort(t, 1.seconds)
        val unsupported = listOf(
            listOf(ShortcutConfig(InputSource.Ring, ShortcutPattern.DoubleTap, ShortcutAction.Menu, Hand.Right)),
            listOf(ShortcutConfig(InputSource.LeftTouchpad, ShortcutPattern.TapThenLongPress, ShortcutAction.Menu, Hand.Right)),
            listOf(longPress(InputSource.LeftTouchpad, ShortcutAction.Menu), longPress(InputSource.RightTouchpad, ShortcutAction.EvenAi)),
            listOf(longPress(InputSource.Ring, ShortcutAction.Menu), longPress(InputSource.Ring, ShortcutAction.EvenAi)),
            listOf(longPress(InputSource.Ring, ShortcutAction.Menu, Hand.Left), longPress(InputSource.LeftTouchpad, ShortcutAction.EvenAi)),
        )
        for (configs in unsupported) assertEquals(PortResult.Unsupported, port.apply(SettingChange.Shortcuts(configs)), "$configs")
        assertTrue(t.sent.isEmpty())
        assertNull(port.settings.value)
    }

    @Test
    fun dominantHandAloneWithoutARing() = runTest {
        val t = FakeTransport()
        assertEquals(PortResult.Ok, G2SettingsPort(t, 1.seconds).setDominantHand(Hand.Left))
        val hand = info(t.sent.single()).appSendDominantHand!!
        assertEquals(SettingMessages.HAND_LEFT, hand.dominantHand)
        assertEquals(0, hand.ringMac.size)
    }

    @Test
    fun silentModeReportUpdatesTheState() {
        val port = G2SettingsPort(FakeTransport(), 1.seconds)
        port.onSilentModeReport(true)
        assertEquals(true, port.settings.value?.silentMode)
    }
}
