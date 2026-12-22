package net.prototux.dotlens.core.features.settings

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.prototux.dotlens.core.device.PortKey
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.SettingChange
import net.prototux.dotlens.core.device.SettingsPort
import net.prototux.dotlens.core.features.Feature
import net.prototux.dotlens.core.features.FeatureContext
import net.prototux.dotlens.core.net.FeatureId
import net.prototux.dotlens.core.providers.settings.SettingsSchema

/** Last result per setting ("brightness", "head_up", ...) and the values that could not be sent yet. */
data class SettingsStatus(val results: Map<String, PortResult> = emptyMap(), val notes: List<String> = emptyList())

/**
 * Applies the user's glasses settings (brightness, auto-brightness, head-up angle, wear detection, silent
 * mode) through [SettingsPort]: on every connect, and whenever
 * the config changes. The UI changes settings by writing the config, so this is the one path to the glasses.
 * A value the glasses already report is not sent again.
 */
class SettingsFeature : Feature {
    override val id = ID
    override val requires: Set<PortKey<*>> = setOf(SettingsPort)
    override val settings: SettingsSchema = GlassesSettingsConfig.schema

    private val statusState = MutableStateFlow(SettingsStatus())
    val status: StateFlow<SettingsStatus> = statusState.asStateFlow()

    override suspend fun run(ctx: FeatureContext) {
        val port = ctx.port(SettingsPort) ?: return
        // What this connection already applied, so an unrelated config edit does not resend everything.
        val applied = mutableMapOf<String, SettingChange>()
        ctx.settings.collect { values ->
            val plan = GlassesSettingsConfig.plan(values, port.settings.value)
            val results = statusState.value.results.toMutableMap()
            for (change in plan.changes) {
                val slot = change.slot()
                if (applied[slot] == change) continue
                val r = port.apply(change)
                results[slot] = r
                if (r == PortResult.Ok) applied[slot] = change else ctx.log("settings: $slot not applied: $r")
            }
            statusState.value = SettingsStatus(results, plan.notes)
        }
    }

    companion object {
        val ID = FeatureId("settings")
    }
}

private fun SettingChange.slot(): String = when (this) {
    is SettingChange.Brightness -> GlassesSettingsConfig.BRIGHTNESS
    is SettingChange.HeadUp -> GlassesSettingsConfig.HEAD_UP
    is SettingChange.WearDetection -> GlassesSettingsConfig.WEAR_DETECTION
    is SettingChange.SilentMode -> GlassesSettingsConfig.SILENT_MODE
    // Sent by the input feature only; never in this feature's plan.
    is SettingChange.Shortcuts -> "shortcuts"
    is SettingChange.DisplayPosition -> "display_position"
    is SettingChange.DoubleTap -> GlassesSettingsConfig.DOUBLE_TAP
    is SettingChange.Language -> GlassesSettingsConfig.LANGUAGE
    is SettingChange.HeadLevel -> "head_level"
}
