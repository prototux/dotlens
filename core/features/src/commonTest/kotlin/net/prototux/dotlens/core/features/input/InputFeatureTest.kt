package net.prototux.nothingeven.core.features.input

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.AiTrigger
import net.prototux.nothingeven.core.device.ForwardedInput
import net.prototux.nothingeven.core.device.GlassesEvent
import net.prototux.nothingeven.core.device.GlassesSettings
import net.prototux.nothingeven.core.device.Hand
import net.prototux.nothingeven.core.device.InputSource
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.SettingChange
import net.prototux.nothingeven.core.device.SettingsPort
import net.prototux.nothingeven.core.device.ShortcutAction
import net.prototux.nothingeven.core.device.ShortcutConfig
import net.prototux.nothingeven.core.device.ShortcutPattern
import net.prototux.nothingeven.core.features.FakeSettings
import net.prototux.nothingeven.core.features.Harness
import net.prototux.nothingeven.core.providers.settings.SchemaResult
import net.prototux.nothingeven.core.providers.settings.SettingValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InputFeatureTest {
    private val feature = InputFeature()

    private fun TestScope.started(port: FakeSettings, values: Map<String, SettingValue>): Harness {
        val h = Harness(this, mapOf(SettingsPort to port), feature)
        h.config[InputFeature.ID] = values
        h.start()
        h.ready()
        return h
    }

    private fun matrix(hand: String, vararg cells: Pair<String, String>) =
        mapOf(InputConfig.DOMINANT_HAND to SettingValue.Text(hand), InputConfig.SHORTCUTS to SettingValue.Pairs(cells.toList()))

    private fun plan(values: Map<String, SettingValue>, current: GlassesSettings? = null) =
        InputConfig.plan(assertIs<SchemaResult.Valid>(InputConfig.schema.resolve(values)).values, current)

    @Test
    fun theMatrixIsSentOnConnectAndAgainAfterEveryRevive() = runTest {
        val port = FakeSettings()
        val h = started(port, matrix("left", "ring.long_press" to "quick_note", "right_touchpad.tap_then_long_press" to "none"))
        val expected = SettingChange.Shortcuts(
            listOf(
                ShortcutConfig(InputSource.Ring, ShortcutPattern.LongPress, ShortcutAction.QuickNote, Hand.Left),
                ShortcutConfig(InputSource.RightTouchpad, ShortcutPattern.TapThenLongPress, ShortcutAction.None, Hand.Left),
            ),
        )
        assertEquals(listOf<SettingChange>(expected), port.applied)
        assertEquals(PortResult.Ok, feature.status.value.result)

        // Resent although the port shows it: the G2 never reports its shortcuts, so that state may be stale.
        port.settings.value = GlassesSettings(shortcuts = expected.shortcuts)
        h.reconnect()
        assertEquals(listOf<SettingChange>(expected, expected), port.applied)
    }

    @Test
    fun aConfigEditSendsTheNewMatrix() = runTest {
        val port = FakeSettings()
        val h = started(port, matrix("right", "ring.long_press" to "menu"))
        h.config[InputFeature.ID] = matrix("right", "ring.long_press" to "translate")
        testScheduler.runCurrent()
        val sent = port.applied.map { (it as SettingChange.Shortcuts).shortcuts.single().action }
        assertEquals(listOf(ShortcutAction.Menu, ShortcutAction.Translate), sent)
    }

    @Test
    fun aRejectedMatrixIsReportedAndTriedAgainOnTheNextConnect() = runTest {
        val port = FakeSettings().apply { answer = { PortResult.Unsupported } }
        val h = started(port, matrix("right", "ring.double_tap" to "menu"))
        assertEquals(PortResult.Unsupported, feature.status.value.result)
        h.reconnect()
        assertEquals(2, port.applied.size)
    }

    @Test
    fun nothingConfiguredLeavesTheGlassesAlone() = runTest {
        val port = FakeSettings()
        started(port, emptyMap())
        assertTrue(port.applied.isEmpty())
        assertNull(feature.status.value.result)
    }

    @Test
    fun theDominantHandAloneIsSentWithTheLastShortcuts() {
        val last = listOf(ShortcutConfig(InputSource.Ring, ShortcutPattern.LongPress, ShortcutAction.EvenAi, Hand.Right))
        val p = plan(mapOf(InputConfig.DOMINANT_HAND to SettingValue.Text("left")), GlassesSettings(shortcuts = last))
        assertEquals(listOf(Hand.Left), p.change?.shortcuts?.map { it.dominantHand })
        val none = plan(mapOf(InputConfig.DOMINANT_HAND to SettingValue.Text("left")))
        assertNull(none.change)
        assertTrue(none.notes.single().contains("set at least one"))
    }

    @Test
    fun aBadCellHoldsBackTheWholeMatrix() {
        assertTrue(plan(mapOf(InputConfig.SHORTCUTS to SettingValue.Pairs(listOf("ring.long_press" to "menu")))).notes.single().contains("dominant hand"))
        assertTrue(plan(matrix("left", "nose.long_press" to "menu")).notes.single().contains("not <source>.<gesture>"))
        assertTrue(plan(matrix("left", "ring.triple_tap" to "menu", "ring.triple_tap" to "none")).notes.single().contains("twice"))
        // Every 2.4.1 pattern name is accepted.
        val all = ShortcutPattern.entries.map { InputConfig.key(InputSource.LeftTouchpad, it) to "none" }
        assertEquals(ShortcutPattern.entries.size, plan(matrix("left", *all.toTypedArray())).change?.shortcuts?.size)
    }

    @Test
    fun cellKeysUseTheConfigNamesAndUnknownActionsAreRejectedByTheSchema() {
        // Moved from SettingsFeatureTest with the matrix keys.
        val key = InputConfig.key(InputSource.RightTouchpad, ShortcutPattern.TapThenLongPress)
        assertEquals("right_touchpad.tap_then_long_press", key)
        val raw = mapOf(InputConfig.SHORTCUTS to SettingValue.Pairs(listOf("ring.single_tap" to "self_destruct")))
        assertIs<SchemaResult.Invalid>(InputConfig.schema.resolve(raw))
        val notes = plan(matrix("right", "nose.tap" to "menu")).notes
        assertTrue(notes.single().contains("nose.tap"))
    }

    @Test
    fun onlyInputIsRelayedToOtherFeatures() = runTest {
        val h = started(FakeSettings(), emptyMap())
        val got = backgroundScope.async(start = CoroutineStart.UNDISPATCHED) { feature.input.take(3).toList() }
        h.driver.events.emit(ForwardedInput.Click)
        h.driver.events.emit(GlassesEvent.Unknown(7, 1, ByteArray(0)))
        h.driver.events.emit(AiTrigger(AiTrigger.Kind.Menu))
        h.driver.events.emit(GlassesEvent.Wear(false))
        testScheduler.runCurrent()
        assertEquals(listOf(ForwardedInput.Click, AiTrigger(AiTrigger.Kind.Menu), GlassesEvent.Wear(false)), got.await())
    }
}
