package net.prototux.nothingeven.core.features

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.GlassesSettings
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.SettingChange
import net.prototux.nothingeven.core.device.SettingsPort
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
    fun theShortcutMatrixIsLeftToTheInputFeature() {
        // Both features sending the matrix would race; InputFeatureTest covers the matrix keys.
        val keys = GlassesSettingsConfig.schema.fields.map { it.key }
        assertTrue("shortcuts" !in keys && "dominant_hand" !in keys, "settings keys: $keys")
    }

    @Test
    fun valuesThatCannotBeSentYetBecomeNotes() {
        val manualWithoutLevel = plan(mapOf("auto_brightness" to SettingValue.Flag(false)))
        assertEquals(emptyList(), manualWithoutLevel.changes)
        assertTrue(manualWithoutLevel.notes.single().startsWith("brightness"))

        val autoOn = plan(mapOf("auto_brightness" to SettingValue.Flag(true)), GlassesSettings(brightness = 70))
        assertEquals(listOf<SettingChange>(SettingChange.Brightness(70, auto = true)), autoOn.changes)
    }
}
