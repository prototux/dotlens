package net.prototux.nothingeven.core.device

import kotlinx.coroutines.flow.StateFlow

/** The settings as last read from the glasses; null fields were not reported. */
data class GlassesSettings(
    val brightness: Int? = null,
    val autoBrightness: Boolean? = null,
    val headUpEnabled: Boolean? = null,
    val headUpAngle: Int? = null,
    val wearDetection: Boolean? = null,
    val silentMode: Boolean? = null,
    val shortcuts: List<ShortcutConfig> = emptyList(),
)

sealed interface SettingChange {
    data class Brightness(val level: Int, val auto: Boolean) : SettingChange
    data class HeadUp(val enabled: Boolean, val angle: Int) : SettingChange
    data class WearDetection(val on: Boolean) : SettingChange
    data class SilentMode(val on: Boolean) : SettingChange
    data class Shortcuts(val shortcuts: List<ShortcutConfig>) : SettingChange
}

interface SettingsPort : Port {
    val settings: StateFlow<GlassesSettings?>

    suspend fun apply(change: SettingChange): PortResult

    companion object Key : PortKey<SettingsPort>("settings")
}
