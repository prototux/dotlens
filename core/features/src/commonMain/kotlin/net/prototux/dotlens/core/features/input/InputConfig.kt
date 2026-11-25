package net.prototux.nothingeven.core.features.input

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
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema

/** The matrix to send, if any, and why the configured one cannot be sent yet. */
internal data class InputPlan(val change: SettingChange.Shortcuts?, val notes: List<String>)

/**
 * The shortcut matrix the user chose: `shortcuts` maps "<source>.<pattern>" to an action, `dominant_hand` is the
 * hand the ring is worn on. A cell left out runs the firmware default (the same as "none"). With neither key set,
 * the glasses' own shortcuts are left alone.
 */
internal object InputConfig {
    const val DOMINANT_HAND = "dominant_hand"
    const val SHORTCUTS = "shortcuts"

    val schema = SettingsSchema(
        listOf(
            Feature.enabledField(default = true),
            SettingField(DOMINANT_HAND, SettingType.Choice, "Dominant hand", choices = configNames<Hand>()),
            SettingField(
                SHORTCUTS, SettingType.Pairs, "Shortcuts",
                choices = configNames<ShortcutAction>(),
                help = "\"<source>.<gesture>\" = action, e.g. \"ring.long_press\" = \"even_ai\"",
            ),
        ),
    )

    fun key(source: InputSource, pattern: ShortcutPattern): String = "${source.configName()}.${pattern.configName()}"

    /**
     * The dominant hand travels in every [ShortcutConfig]; without one configured, the one last sent ([current])
     * is kept.
     */
    fun plan(v: SettingValues, current: GlassesSettings?): InputPlan {
        val notes = mutableListOf<String>()
        val configured = v.has(SHORTCUTS)
        val handName = v.textOrNull(DOMINANT_HAND)
        if (!configured && handName == null) return InputPlan(null, notes)
        val hand = handName?.let { fromConfigName<Hand>(it) } ?: current?.shortcuts?.firstOrNull()?.dominantHand
        if (hand == null) return InputPlan(null, notes + "shortcuts: set the dominant hand")
        val matrix = if (configured) {
            parse(v.pairs(SHORTCUTS), hand, notes) ?: return InputPlan(null, notes)
        } else {
            current?.shortcuts.orEmpty().map { it.copy(dominantHand = hand) }.ifEmpty {
                return InputPlan(null, notes + "shortcuts: the dominant hand is sent with the shortcuts; set at least one")
            }
        }
        return InputPlan(SettingChange.Shortcuts(matrix), notes)
    }

    /** A bad or repeated cell holds back the whole matrix: a partial one would reset the cells left out. */
    private fun parse(pairs: List<Pair<String, String>>, hand: Hand, notes: MutableList<String>): List<ShortcutConfig>? {
        val out = pairs.map { (key, actionName) ->
            val source = fromConfigName<InputSource>(key.substringBefore('.'))
            val pattern = fromConfigName<ShortcutPattern>(key.substringAfter('.', ""))
            val action = fromConfigName<ShortcutAction>(actionName)
            if (source == null || pattern == null || action == null) {
                notes += "shortcuts: '$key' is not <source>.<gesture> " +
                    "(sources ${configNames<InputSource>()}, gestures ${configNames<ShortcutPattern>()})"
                return null
            }
            ShortcutConfig(source, pattern, action, hand)
        }
        val twice = out.groupBy { it.source to it.pattern }.filterValues { it.size > 1 }.keys.firstOrNull()
        if (twice != null) {
            notes += "shortcuts: ${key(twice.first, twice.second)} is set twice"
            return null
        }
        return out
    }
}
