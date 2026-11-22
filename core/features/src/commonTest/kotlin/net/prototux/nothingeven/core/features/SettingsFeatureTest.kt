package net.prototux.nothingeven.core.features

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.GlassesSettings
import net.prototux.nothingeven.core.device.Hand
import net.prototux.nothingeven.core.device.InputSource
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.SettingChange
import net.prototux.nothingeven.core.device.SettingsPort
import net.prototux.nothingeven.core.device.ShortcutAction
import net.prototux.nothingeven.core.device.ShortcutConfig
import net.prototux.nothingeven.core.device.ShortcutPattern
import net.prototux.nothingeven.core.features.settings.GlassesSettingsConfig
import net.prototux.nothingeven.core.features.settings.SettingsFeature
import net.prototux.nothingeven.core.providers.settings.SchemaResult
import net.prototux.nothingeven.core.providers.settings.SettingValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SettingsFeatureTest {
    private val feature = SettingsFeature()

    private fun TestScope.started(port: FakeSettings, values: Map<String, SettingValue>): Harness {
        val h = Harness(this, mapOf(SettingsPort to port), feature)
        h.config[SettingsFeature.ID] = values
        h.start()
        h.ready()
        return h
    }

    private fun plan(values: Map<String, SettingValue>, current: GlassesSettings? = null) =
        GlassesSettingsConfig.plan(assertIs<SchemaResult.Valid>(GlassesSettingsConfig.schema.resolve(values)).values, current)

    @Test
    fun onlyTheSettingsTheUserChoseAreSent() = runTest {
        val port = FakeSettings()
        started(port, mapOf("brightness" to SettingValue.Integer(40), "silent_mode" to SettingValue.Flag(true)))
        assertEquals(listOf(SettingChange.Brightness(40, auto = false), SettingChange.SilentMode(true)), port.applied)
        assertEquals(PortResult.Ok, feature.status.value.results["brightness"])
    }

    @Test
    fun whatTheGlassesAlreadyReportIsNotSentAgain() = runTest {
        val port = FakeSettings(GlassesSettings(brightness = 40, autoBrightness = false, silentMode = false, wearDetection = true))
        started(
            port,
            mapOf(
                "brightness" to SettingValue.Integer(40),
                "silent_mode" to SettingValue.Flag(true),
                "wear_detection" to SettingValue.Flag(true),
            ),
        )
        assertEquals(listOf<SettingChange>(SettingChange.SilentMode(true)), port.applied)
    }

    @Test
    fun aConfigEditSendsOnlyWhatChangedAndAReviveSendsAllAgain() = runTest {
        val port = FakeSettings()
        val h = started(port, mapOf("wear_detection" to SettingValue.Flag(true)))
        h.config[SettingsFeature.ID] = mapOf("wear_detection" to SettingValue.Flag(true), "head_up_angle" to SettingValue.Integer(30))
        testScheduler.runCurrent()
        // The glasses never reported a head-up switch, so setting an angle turns head-up on.
        assertEquals(listOf(SettingChange.WearDetection(true), SettingChange.HeadUp(true, 30)), port.applied)

        h.reconnect()
        assertEquals(4, port.applied.size)
    }

    @Test
    fun theShortcutMatrixCarriesTapThenLongPressAndTheDominantHand() = runTest {
        val port = FakeSettings()
        port.answer = { if (it is SettingChange.Shortcuts) PortResult.Unsupported else PortResult.Ok }
        val key = GlassesSettingsConfig.shortcutKey(InputSource.RightTouchpad, ShortcutPattern.TapThenLongPress)
        assertEquals("right_touchpad.tap_then_long_press", key)
        started(
            port,
            mapOf(
                "dominant_hand" to SettingValue.Text("left"),
                "shortcuts" to SettingValue.Pairs(listOf(key to "even_ai", "ring.double_tap" to "menu")),
            ),
        )
        val sent = assertIs<SettingChange.Shortcuts>(port.applied.single())
        assertEquals(
            listOf(
                ShortcutConfig(InputSource.RightTouchpad, ShortcutPattern.TapThenLongPress, ShortcutAction.EvenAi, Hand.Left),
                ShortcutConfig(InputSource.Ring, ShortcutPattern.DoubleTap, ShortcutAction.Menu, Hand.Left),
            ),
            sent.shortcuts,
        )
        assertEquals(PortResult.Unsupported, feature.status.value.results["shortcuts"])
    }

    @Test
    fun valuesThatCannotBeSentYetBecomeNotes() {
        val manualWithoutLevel = plan(mapOf("auto_brightness" to SettingValue.Flag(false)))
        assertEquals(emptyList(), manualWithoutLevel.changes)
        assertTrue(manualWithoutLevel.notes.single().startsWith("brightness"))

        val badKey = plan(
            mapOf("dominant_hand" to SettingValue.Text("right"), "shortcuts" to SettingValue.Pairs(listOf("nose.tap" to "menu"))),
        )
        assertEquals(emptyList(), badKey.changes)
        assertTrue(badKey.notes.single().contains("nose.tap"))

        val noHand = plan(mapOf("shortcuts" to SettingValue.Pairs(listOf("ring.single_tap" to "menu"))))
        assertTrue(noHand.notes.single().contains("dominant hand"))

        val autoOn = plan(mapOf("auto_brightness" to SettingValue.Flag(true)), GlassesSettings(brightness = 70))
        assertEquals(listOf<SettingChange>(SettingChange.Brightness(70, auto = true)), autoOn.changes)
    }

    @Test
    fun unknownActionsAreRejectedByTheSchema() {
        val raw = mapOf("shortcuts" to SettingValue.Pairs(listOf("ring.single_tap" to "self_destruct")))
        assertIs<SchemaResult.Invalid>(GlassesSettingsConfig.schema.resolve(raw))
    }
}
