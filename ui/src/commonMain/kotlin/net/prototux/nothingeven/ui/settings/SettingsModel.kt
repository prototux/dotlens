package net.prototux.nothingeven.ui.settings

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import net.prototux.nothingeven.ui.common.ActionStatus
import net.prototux.nothingeven.ui.common.ActionTracker
import net.prototux.nothingeven.ui.common.SettingsEditor
import net.prototux.nothingeven.ui.common.guarded
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.model.AppSettings
import net.prototux.nothingeven.ui.model.DarkMode
import net.prototux.nothingeven.ui.model.Endpoint
import net.prototux.nothingeven.ui.model.EndpointKind
import net.prototux.nothingeven.ui.model.EndpointUrl
import net.prototux.nothingeven.ui.model.Feature
import net.prototux.nothingeven.ui.model.ThemeId

data class EndpointCheck(val testing: Boolean = false, val result: Outcome? = null)

data class SettingsUi(
    val settings: AppSettings = AppSettings(),
    val checks: Map<EndpointKind, EndpointCheck> = emptyMap(),
    /** The "turn Even cloud on?" confirmation is showing. */
    val confirmingEvenCloud: Boolean = false,
    val actions: ActionStatus = ActionStatus(),
)

/**
 * App settings. Theme changes only edit [AppSettings]: the theme is pure UI state and never touches the
 * link. Turning Even cloud on needs an explicit confirmation; turning it off never does.
 */
class SettingsModel(private val graph: AppGraph, scope: CoroutineScope) {
    private val actions = ActionTracker(scope)
    private val editor = SettingsEditor(graph.settings, actions, scope)
    private val checks = MutableStateFlow<Map<EndpointKind, EndpointCheck>>(emptyMap())
    private val confirming = MutableStateFlow(false)

    val state: StateFlow<SettingsUi> =
        combine(graph.settings.settings, checks, confirming, actions.status) { s, c, confirm, a -> SettingsUi(s, c, confirm, a) }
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

    fun setEndpoint(kind: EndpointKind, url: String, model: String) {
        checks.update { it - kind }
        editor.edit(SAVE) { s -> s.copy(endpoints = s.endpoints + (kind to s.endpoint(kind).copy(url = url, model = model))) }
    }

    /** Checks the URL locally, then sends one request through the app's HTTP client. Unsaved values may be tested. */
    fun testEndpoint(endpoint: Endpoint) {
        val kind = endpoint.kind
        EndpointUrl.problem(endpoint.url)?.let { problem ->
            checks.update { it + (kind to EndpointCheck(result = Outcome.Failed(problem))) }
            return
        }
        actions.run(testName(kind)) {
            checks.update { it + (kind to EndpointCheck(testing = true)) }
            val result = guarded { graph.endpoints.test(endpoint) }
            checks.update { it + (kind to EndpointCheck(result = result)) }
            result
        }
    }

    fun exportConfig() = actions.run(EXPORT) { graph.settings.export() }

    fun importConfig() = actions.run(IMPORT) { graph.settings.import() }

    fun dismissNotice() = actions.dismiss()

    companion object {
        const val SAVE = "Save settings"
        const val EXPORT = "Export config"
        const val IMPORT = "Import config"

        fun testName(kind: EndpointKind) = "Test ${kind.label}"
    }
}
