package net.prototux.dotlens.core.features.settings

import net.prototux.dotlens.core.device.DoubleTapAction
import net.prototux.dotlens.core.device.GlassesSettings
import net.prototux.dotlens.core.device.SettingChange
import net.prototux.dotlens.core.features.Feature
import net.prototux.dotlens.core.providers.settings.SettingField
import net.prototux.dotlens.core.providers.settings.SettingType
import net.prototux.dotlens.core.providers.settings.SettingValue
import net.prototux.dotlens.core.providers.settings.SettingValues
import net.prototux.dotlens.core.providers.settings.SettingsSchema

/** What to send, and why some configured values could not be sent yet. */
internal data class SettingsPlan(val changes: List<SettingChange>, val notes: List<String>)

/**
 * Glasses settings the user chose. Every key is optional: an unset key leaves the glasses' own value alone,
 * so connecting never overwrites a setting made on the glasses or in another app. The shortcut matrix and the
 * dominant hand are the input feature's (`InputConfig`).
 */
internal object GlassesSettingsConfig {
    const val BRIGHTNESS = "brightness"
    const val AUTO_BRIGHTNESS = "auto_brightness"
    const val HEAD_UP = "head_up"
    const val HEAD_UP_ANGLE = "head_up_angle"
    const val WEAR_DETECTION = "wear_detection"
    const val SILENT_MODE = "silent_mode"

    /** Of the G1 (`[g1]`). */
    const val DISPLAY_HEIGHT = "display_height"
    const val DISPLAY_DEPTH = "display_depth"
    const val DOUBLE_TAP = "double_tap"
    const val LANGUAGE = "language"

    /** G2 ranges (:device:g2 `SettingMessages.BRIGHTNESS_RANGE`, `HEAD_UP_ANGLE_RANGE`); unverified on hardware. */
    private val BRIGHTNESS_RANGE = 0.0..100.0
    private val HEAD_UP_ANGLE_RANGE = 0.0..60.0

    val schema = SettingsSchema(
        listOf(
            Feature.enabledField(default = true),
            SettingField(BRIGHTNESS, SettingType.Integer, "Brightness", range = BRIGHTNESS_RANGE),
            SettingField(AUTO_BRIGHTNESS, SettingType.Flag, "Automatic brightness"),
            SettingField(HEAD_UP, SettingType.Flag, "Head-up display"),
            SettingField(HEAD_UP_ANGLE, SettingType.Integer, "Head-up angle (°)", range = HEAD_UP_ANGLE_RANGE),
            SettingField(WEAR_DETECTION, SettingType.Flag, "Wear detection"),
            SettingField(SILENT_MODE, SettingType.Flag, "Silent mode"),
            SettingField(DISPLAY_HEIGHT, SettingType.Integer, "Picture height", range = 0.0..8.0),
            SettingField(DISPLAY_DEPTH, SettingType.Integer, "Picture distance", range = 1.0..9.0),
            SettingField(DOUBLE_TAP, SettingType.Text, "Double tap", choices = DoubleTapAction.entries.map { it.name }),
            SettingField(LANGUAGE, SettingType.Text, "Language of the glasses"),
        ),
    )

    fun plan(v: SettingValues, current: GlassesSettings?): SettingsPlan {
        val notes = mutableListOf<String>()
        val changes = listOfNotNull(
            brightness(v, current, notes),
            headUp(v, current, notes),
            v.flagOrNull(WEAR_DETECTION)?.takeIf { it != current?.wearDetection }?.let { SettingChange.WearDetection(it) },
            v.flagOrNull(SILENT_MODE)?.takeIf { it != current?.silentMode }?.let { SettingChange.SilentMode(it) },
            position(v, current),
            v.textOrNull(DOUBLE_TAP)?.let { name -> DoubleTapAction.entries.firstOrNull { it.name == name } }
                ?.takeIf { it != current?.doubleTap }?.let { SettingChange.DoubleTap(it) },
            v.textOrNull(LANGUAGE)?.takeIf { it.isNotBlank() }?.let { SettingChange.Language(it) },
        )
        return SettingsPlan(changes, notes)
    }

    /** The glasses take both numbers at once. */
    private fun position(v: SettingValues, current: GlassesSettings?): SettingChange? {
        val height = v.intOrNull(DISPLAY_HEIGHT)?.toInt() ?: return null
        val depth = v.intOrNull(DISPLAY_DEPTH)?.toInt() ?: return null
        if (current?.displayHeight == height && current.displayDepth == depth) return null
        return SettingChange.DisplayPosition(height, depth)
    }

    /** A manual level implies auto off; auto on needs no level (the G2 does not send one then). */
    private fun brightness(v: SettingValues, current: GlassesSettings?, notes: MutableList<String>): SettingChange? {
        val level = v.intOrNull(BRIGHTNESS)?.toInt()
        val auto = v.flagOrNull(AUTO_BRIGHTNESS) ?: if (level != null) false else return null
        val effectiveLevel = level ?: current?.brightness
        if (!auto && effectiveLevel == null) {
            notes += "brightness: set a level to turn automatic brightness off"
            return null
        }
        if (current != null && current.autoBrightness == auto && (auto || current.brightness == effectiveLevel)) return null
        return SettingChange.Brightness(effectiveLevel ?: 0, auto)
    }

    private fun headUp(v: SettingValues, current: GlassesSettings?, notes: MutableList<String>): SettingChange? {
        val on = v.flagOrNull(HEAD_UP)
        val angle = v.intOrNull(HEAD_UP_ANGLE)?.toInt()
        if (on == null && angle == null) return null
        val enabled = on ?: current?.headUpEnabled ?: true
        val effectiveAngle = angle ?: current?.headUpAngle
        if (effectiveAngle == null) {
            notes += "head-up: set an angle (the glasses have not reported theirs)"
            return null
        }
        if (current != null && current.headUpEnabled == enabled && current.headUpAngle == effectiveAngle) return null
        return SettingChange.HeadUp(enabled, effectiveAngle)
    }
}
