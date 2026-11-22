package net.prototux.nothingeven.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.GlassesSettings
import net.prototux.nothingeven.core.device.Hand
import net.prototux.nothingeven.core.device.InputSource
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.SettingChange
import net.prototux.nothingeven.core.device.ShortcutAction
import net.prototux.nothingeven.core.device.ShortcutConfig
import net.prototux.nothingeven.core.device.ShortcutPattern
import net.prototux.nothingeven.ui.glasses.GlassesLimits
import net.prototux.nothingeven.ui.glasses.GlassesSettingsModel
import net.prototux.nothingeven.ui.glasses.ShortcutMatrix
import net.prototux.nothingeven.ui.glasses.ShortcutSlot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class GlassesSettingsModelTest {
    private val ringDouble = ShortcutSlot(InputSource.Ring, ShortcutPattern.DoubleTap)

    @Test
    fun defaultsUntilTheGlassesReport() = runTest {
        val graph = FakeGraph()
        val model = GlassesSettingsModel(graph, backgroundScope)
        runCurrent()
        assertFalse(model.state.value.reported)
        assertEquals(GlassesLimits.HEAD_UP_DEFAULT, model.state.value.headUpAngle)

        graph.devices.glassesSettings.value = GlassesSettings(brightness = 30, headUpAngle = 40, silentMode = true)
        runCurrent()
        val ui = model.state.value
        assertTrue(ui.reported)
        assertEquals(30, ui.brightness)
        assertEquals(40, ui.headUpAngle)
        assertTrue(ui.silentMode)
    }

    @Test
    fun valuesAreClampedToTheOfferedRanges() = runTest {
        val graph = FakeGraph()
        val model = GlassesSettingsModel(graph, backgroundScope)
        model.setBrightness(250, auto = false)
        model.setHeadUp(true, -5)
        settle()
        assertEquals(listOf(SettingChange.Brightness(100, false), SettingChange.HeadUp(true, 0)), graph.devices.applied)
    }

    @Test
    fun resetKeepsTheReportedHeadUpSwitch() = runTest {
        val graph = FakeGraph()
        graph.devices.glassesSettings.value = GlassesSettings(headUpEnabled = true, headUpAngle = 50)
        val model = GlassesSettingsModel(graph, backgroundScope)
        runCurrent()
        model.resetHeadUpAngle()
        settle()
        assertEquals(listOf<SettingChange>(SettingChange.HeadUp(true, GlassesLimits.HEAD_UP_DEFAULT)), graph.devices.applied)
    }

    @Test
    fun theLastSliderValueWinsWhileASendIsInFlight() = runTest {
        val graph = FakeGraph()
        graph.devices.portDelay = 1.seconds
        val model = GlassesSettingsModel(graph, backgroundScope)
        model.setBrightness(10, false)
        runCurrent()
        model.setBrightness(20, false)
        model.setBrightness(30, false)
        settle()
        assertEquals(listOf(10, 30), graph.devices.applied.map { (it as SettingChange.Brightness).level })
    }

    @Test
    fun theMatrixHasEveryPatternOnEverySource() {
        val configs = ShortcutMatrix.from(emptyList()).toConfigs()
        assertEquals(InputSource.entries.size * ShortcutPattern.entries.size, configs.size)
        assertEquals(configs.size, configs.map { it.source to it.pattern }.toSet().size)
        assertTrue(configs.all { it.action == ShortcutAction.None && it.dominantHand == Hand.Right })
    }

    @Test
    fun shortcutEditsStayADraftUntilApplied() = runTest {
        val graph = FakeGraph()
        graph.devices.glassesSettings.value = GlassesSettings(
            shortcuts = listOf(ShortcutConfig(InputSource.LeftTouchpad, ShortcutPattern.LongPress, ShortcutAction.EvenAi, Hand.Left)),
        )
        val model = GlassesSettingsModel(graph, backgroundScope)
        model.setShortcut(ringDouble, ShortcutAction.Menu)
        runCurrent()

        val ui = model.state.value
        assertTrue(ui.shortcutsEdited)
        assertEquals(ShortcutAction.Menu, ui.shortcuts.action(ringDouble))
        assertEquals(ShortcutAction.EvenAi, ui.shortcuts.action(ShortcutSlot(InputSource.LeftTouchpad, ShortcutPattern.LongPress)))
        assertEquals(Hand.Left, ui.shortcuts.dominantHand, "the draft starts from what the glasses reported")
        assertTrue(graph.devices.applied.isEmpty())

        model.applyShortcuts()
        runCurrent()
        val sent = (graph.devices.applied.single() as SettingChange.Shortcuts).shortcuts
        assertEquals(12, sent.size)
        assertEquals(ShortcutAction.Menu, sent.single { it.source == InputSource.Ring && it.pattern == ShortcutPattern.DoubleTap }.action)
        assertFalse(model.state.value.shortcutsEdited)
    }

    @Test
    fun aRejectedMatrixKeepsTheDraft() = runTest {
        val graph = FakeGraph()
        graph.devices.result = PortResult.Unsupported
        val model = GlassesSettingsModel(graph, backgroundScope)
        model.setShortcut(ringDouble, ShortcutAction.Translate)
        model.applyShortcuts()
        runCurrent()
        assertTrue(model.state.value.shortcutsEdited)
        assertEquals(ShortcutAction.Translate, model.state.value.shortcuts.action(ringDouble))

        model.revertShortcuts()
        runCurrent()
        assertFalse(model.state.value.shortcutsEdited)
        assertEquals(ShortcutAction.None, model.state.value.shortcuts.action(ringDouble))
    }
}
