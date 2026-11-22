package net.prototux.nothingeven.ui.graph.live

import net.prototux.nothingeven.core.data.config.AppConfig
import net.prototux.nothingeven.core.data.config.InputConfig
import net.prototux.nothingeven.core.device.SettingChange

/**
 * [this] config with a glasses setting the user applied: `[display]` for the settings feature, `[input]` (the
 * input feature's `<source>.<gesture>=<action>` cells and the dominant hand, decision I34) for the matrix.
 */
internal fun AppConfig.remember(change: SettingChange): AppConfig = when (change) {
    is SettingChange.Brightness -> copy(display = display.copy(brightness = change.level, autoBrightness = change.auto))
    is SettingChange.HeadUp -> copy(display = display.copy(headUp = change.enabled, headUpAngle = change.angle))
    is SettingChange.WearDetection -> copy(display = display.copy(wearDetection = change.on))
    is SettingChange.SilentMode -> copy(display = display.copy(silentMode = change.on))
    is SettingChange.Shortcuts -> copy(
        input = InputConfig(
            dominantHand = change.shortcuts.firstOrNull()?.dominantHand?.configName() ?: input.dominantHand,
            shortcuts = change.shortcuts.map { "${it.source.configName()}.${it.pattern.configName()}=${it.action.configName()}" },
        ),
    )
}
