package net.prototux.nothingeven.core.features.notes

import net.prototux.nothingeven.core.features.Feature
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema

/** `[notes]` as the feature sees it; [backend] is only compared, so a switch reloads the list. */
internal data class NotesSettings(val backend: String, val language: String?) {
    companion object {
        const val BACKEND = "backend"
        const val LANGUAGE = "language"

        val schema = SettingsSchema(
            listOf(
                Feature.enabledField(default = true),
                SettingField(BACKEND, SettingType.Text, "Back-end", default = SettingValue.Text("local")),
                SettingField(LANGUAGE, SettingType.Text, "Dictation language", help = "Empty: the speech server's own setting"),
            ),
        )

        fun from(v: SettingValues) = NotesSettings(v.text(BACKEND), v.textOrNull(LANGUAGE)?.takeIf { it.isNotBlank() })
    }
}
