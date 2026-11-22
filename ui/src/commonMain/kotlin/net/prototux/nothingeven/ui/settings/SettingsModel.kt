package net.prototux.nothingeven.ui.settings

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import net.prototux.nothingeven.ui.common.ActionStatus
import net.prototux.nothingeven.ui.common.ActionTracker
import net.prototux.nothingeven.ui.common.SettingsEditor
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.model.AppSettings
import net.prototux.nothingeven.ui.model.DarkMode
import net.prototux.nothingeven.ui.model.Feature
import net.prototux.nothingeven.ui.model.ThemeId

data class SettingsUi(
    val settings: AppSettings = AppSettings(),
    /** The "turn Even cloud on?" confirmation is showing. */
    val confirmingEvenCloud: Boolean = false,
    val actions: ActionStatus = ActionStatus(),
)

/**
 * App settings. Theme changes only edit [AppSettings]: the theme is pure UI state and never touches the
 * link. Turning Even cloud on needs an explicit confirmation; turning it off never does. Servers, models and
 * keys are not here (D38, D41): they are the Providers screen's.
 */
class SettingsModel(private val graph: AppGraph, scope: CoroutineScope) {
    private val actions = ActionTracker(scope)
    private val editor = SettingsEditor(graph.settings, actions, scope)
    private val confirming = MutableStateFlow(false)

    val state: StateFlow<SettingsUi> =
        combine(graph.settings.settings, confirming, actions.status) { s, confirm, a -> SettingsUi(s, confirm, a) }
            .stateIn(scope, SharingStarted.Eagerly, SettingsUi(graph.settings.settings.value))

    fun setTheme(theme: ThemeId) = editor.edit(SAVE) { it.copy(theme = theme) }

    fun setDarkMode(mode: DarkMode) = editor.edit(SAVE) { it.copy(darkMode = mode) }

    fun setDynamicColor(on: Boolean) = editor.edit(SAVE) { it.copy(dynamicColor = on) }

    /** On asks for confirmation first ([confirmEvenCloud]); off applies at once. */
    fun requestEvenCloud(on: Boolean) {
        if (on) confirming.value = true else editor.edit(SAVE) { it.withEvenCloud(false) }
    }

    fun confirmEvenCloud() {
        confirming.value = false
        editor.edit(SAVE) { it.withEvenCloud(true) }
    }

    fun cancelEvenCloud() {
        confirming.value = false
    }

    fun setFeatureEnabled(feature: Feature, on: Boolean) =
        editor.edit(SAVE) { it.withFeature(feature) { f -> f.copy(enabled = on) } }

    /** Ignored unless the master switch is on and Even cloud can serve [feature]. */
    fun setFeatureEvenCloud(feature: Feature, on: Boolean) = editor.edit(SAVE) { s ->
        if (on && (!s.evenCloud || !feature.evenCloudCapable)) s else s.withFeature(feature) { it.copy(evenCloud = on) }
    }

    fun exportConfig() = actions.run(EXPORT) { graph.settings.export() }

    fun importConfig() = actions.run(IMPORT) { graph.settings.import() }

    fun dismissNotice() = actions.dismiss()

    companion object {
        const val SAVE = "Save settings"
        const val EXPORT = "Export config"
        const val IMPORT = "Import config"
    }
}
