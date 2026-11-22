package net.prototux.nothingeven.core.features.settings

import net.prototux.nothingeven.core.device.GlassesSettings
import net.prototux.nothingeven.core.device.Hand
import net.prototux.nothingeven.core.device.InputSource
import net.prototux.nothingeven.core.device.SettingChange
import net.prototux.nothingeven.core.device.ShortcutAction
import net.prototux.nothingeven.core.device.ShortcutConfig
import net.prototux.nothingeven.core.device.ShortcutPattern
import net.prototux.nothingeven.core.features.Feature
import net.prototux.nothingeven.core.features.configName
import net.prototux.nothingeven.core.features.configNames
import net.prototux.nothingeven.core.features.fromConfigName
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema

/** What to send, and why some configured values could not be sent yet. */
internal data class SettingsPlan(val changes: List<SettingChange>, val notes: List<String>)

/**
 * Glasses settings the user chose. Every key is optional: an unset key leaves the glasses' own value alone,
 * so connecting never overwrites a setting made on the glasses or in another app.
 */
internal object GlassesSettingsConfig {
    const val BRIGHTNESS = "brightness"
    const val AUTO_BRIGHTNESS = "auto_brightness"
    const val HEAD_UP = "head_up"
    const val HEAD_UP_ANGLE = "head_up_angle"
    const val WEAR_DETECTION = "wear_detection"
    const val SILENT_MODE = "silent_mode"
    const val DOMINANT_HAND = "dominant_hand"
    const val SHORTCUTS = "shortcuts"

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
            SettingField(DOMINANT_HAND, SettingType.Choice, "Dominant hand", choices = configNames<Hand>()),
            SettingField(
                SHORTCUTS, SettingType.Pairs, "Shortcuts",
                choices = configNames<ShortcutAction>(),
                help = "\"<source>.<gesture>\" = action, e.g. \"right_touchpad.tap_then_long_press\" = \"even_ai\"",
            ),
        ),
    )

    /** The config key of one cell of the shortcut matrix. */
    fun shortcutKey(source: InputSource, pattern: ShortcutPattern): String = "${source.configName()}.${pattern.configName()}"

    fun plan(v: SettingValues, current: GlassesSettings?): SettingsPlan {
        val notes = mutableListOf<String>()
        val changes = listOfNotNull(
            brightness(v, current, notes),
            headUp(v, current, notes),
            v.flagOrNull(WEAR_DETECTION)?.takeIf { it != current?.wearDetection }?.let { SettingChange.WearDetection(it) },
            v.flagOrNull(SILENT_MODE)?.takeIf { it != current?.silentMode }?.let { SettingChange.SilentMode(it) },
            shortcuts(v, current, notes),
        )
        return SettingsPlan(changes, notes)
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

    /** The configured cells, all with the dominant hand; a bad cell holds back the whole matrix. */
    private fun shortcuts(v: SettingValues, current: GlassesSettings?, notes: MutableList<String>): SettingChange? {
        val configured = v.has(SHORTCUTS)
        val handName = v.textOrNull(DOMINANT_HAND)
        if (!configured && handName == null) return null
        val hand = handName?.let { fromConfigName<Hand>(it) } ?: current?.shortcuts?.firstOrNull()?.dominantHand
        if (hand == null) {
            notes += "shortcuts: set the dominant hand"
            return null
        }
        val wanted = if (configured) {
            parseShortcuts(v.pairs(SHORTCUTS), hand, notes) ?: return null
        } else {
            current?.shortcuts.orEmpty().map { it.copy(dominantHand = hand) }.ifEmpty {
                notes += "shortcuts: the glasses have not reported their shortcuts; set them to change the dominant hand"
                return null
            }
        }
        if (current != null && wanted.toSet() == current.shortcuts.toSet()) return null
        return SettingChange.Shortcuts(wanted)
    }

    private fun parseShortcuts(pairs: List<Pair<String, String>>, hand: Hand, notes: MutableList<String>): List<ShortcutConfig>? {
        val out = pairs.map { (key, actionName) ->
            val source = fromConfigName<InputSource>(key.substringBefore('.'))
            val pattern = fromConfigName<ShortcutPattern>(key.substringAfter('.', ""))
            val action = fromConfigName<ShortcutAction>(actionName)
            if (source == null || pattern == null || action == null) {
                notes += "shortcuts: '$key' is not <source>.<gesture> (sources ${configNames<InputSource>()}, gestures ${configNames<ShortcutPattern>()})"
                return null
            }
            ShortcutConfig(source, pattern, action, hand)
        }
        val duplicate = out.groupBy { it.source to it.pattern }.filterValues { it.size > 1 }.keys.firstOrNull()
        if (duplicate != null) {
            notes += "shortcuts: ${shortcutKey(duplicate.first, duplicate.second)} is set twice"
            return null
        }
        return out
    }
}
