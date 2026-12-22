package net.prototux.dotlens.core.device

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
    val displayHeight: Int? = null,
    val displayDepth: Int? = null,
    val doubleTap: DoubleTapAction? = null,
    /** Between [HeadLevelStep.Start] and the wearer's tap, or [HeadLevelStep.Cancel]. */
    val levelling: Boolean = false,
)

/** What a double tap on the resting lens does (G1; the G2 has the shortcut matrix). */
enum class DoubleTapAction { None, Dashboard, Navigate, Translate, Teleprompt, Transcribe }

/** Teaching the glasses which head position is level (G1): the wearer looks straight ahead and confirms. */
enum class HeadLevelStep { Start, Confirm, Cancel, Reset }

sealed interface SettingChange {
    data class Brightness(val level: Int, val auto: Boolean) : SettingChange
    data class HeadUp(val enabled: Boolean, val angle: Int) : SettingChange
    data class WearDetection(val on: Boolean) : SettingChange
    data class SilentMode(val on: Boolean) : SettingChange
    data class Shortcuts(val shortcuts: List<ShortcutConfig>) : SettingChange

    /** Where the picture sits: [height] up or down, [depth] how far away it seems. [preview]: show it while choosing. */
    data class DisplayPosition(val height: Int, val depth: Int, val preview: Boolean = false) : SettingChange
    data class DoubleTap(val action: DoubleTapAction) : SettingChange

    /** The language of the glasses' own texts, as a two-letter code. */
    data class Language(val code: String) : SettingChange
    data class HeadLevel(val step: HeadLevelStep) : SettingChange
}

interface SettingsPort : Port {
    val settings: StateFlow<GlassesSettings?>

    suspend fun apply(change: SettingChange): PortResult

    companion object Key : PortKey<SettingsPort>("settings")
}
