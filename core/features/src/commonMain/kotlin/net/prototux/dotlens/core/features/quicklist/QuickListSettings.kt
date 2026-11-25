package net.prototux.nothingeven.core.features.quicklist

import net.prototux.nothingeven.core.features.Feature
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** `[quicklist]` as the feature sees it; [backend] is only compared, so a switch restarts the mirror. */
internal data class QuickListSettings(val backend: String, val showDone: Boolean, val poll: Duration) {
    companion object {
        const val BACKEND = "backend"
        const val SHOW_DONE = "show_done"
        const val POLL_S = "poll_s"

        val schema = SettingsSchema(
            listOf(
                Feature.enabledField(default = true),
                SettingField(BACKEND, SettingType.Text, "Back-end", default = SettingValue.Text("local")),
                SettingField(SHOW_DONE, SettingType.Flag, "Show ticked tasks", default = SettingValue.Flag(true)),
                SettingField(POLL_S, SettingType.Integer, "Check for changes every (s)", default = SettingValue.Integer(300), range = 30.0..86_400.0),
            ),
        )

        fun from(v: SettingValues) = QuickListSettings(v.text(BACKEND), v.flag(SHOW_DONE), v.int(POLL_S).seconds)
    }
}
