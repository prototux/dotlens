package net.prototux.nothingeven.ui.apps.translate

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import net.prototux.nothingeven.ui.apps.editApps
import net.prototux.nothingeven.ui.apps.refused
import net.prototux.nothingeven.ui.common.ActionStatus
import net.prototux.nothingeven.ui.common.ActionTracker
import net.prototux.nothingeven.ui.common.SettingsEditor
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.model.AppSettings
import net.prototux.nothingeven.ui.model.Feature
import net.prototux.nothingeven.ui.model.Languages
import net.prototux.nothingeven.ui.model.TranslateSettings
import net.prototux.nothingeven.ui.providers.ProvidersModel

data class TranslateUi(
    val settings: TranslateSettings = TranslateSettings(),
    val enabled: Boolean = true,
    val actions: ActionStatus = ActionStatus(),
)

/** Translate: the language pair and what the glasses show. Who translates (LLM or LibreTranslate, D32) is [providers]. */
class TranslateModel(graph: AppGraph, scope: CoroutineScope) {
    private val actions = ActionTracker(scope)
    private val editor = SettingsEditor(graph.settings, actions, scope)

    val providers = ProvidersModel(graph, scope, listOf(PROVIDER_KIND))

    val state: StateFlow<TranslateUi> = combine(graph.settings.settings, actions.status) { s, a -> s.toUi(a) }
        .stateIn(scope, SharingStarted.Eagerly, graph.settings.settings.value.toUi(ActionStatus()))

    /** [Languages.AUTO] or a known code. */
    fun setSource(code: String) {
        val known = code == Languages.AUTO || Languages.ALL.any { it.code == code }
        if (actions.refused(SAVE, if (known) null else "Unknown language $code")) return
        edit { it.copy(sourceLanguage = code) }
    }

    /** A known code other than the source. */
    fun setTarget(code: String) {
        val problem = when {
            Languages.ALL.none { it.code == code } -> "Pick the language to translate into"
            code == state.value.settings.sourceLanguage -> "The target is the same language as the source"
            else -> null
        }
        if (actions.refused(SAVE, problem)) return
        edit { it.copy(targetLanguage = code) }
    }

    fun setShowOriginal(on: Boolean) = edit { it.copy(showOriginal = on) }

    fun dismissNotice() = actions.dismiss()

    private fun edit(change: (TranslateSettings) -> TranslateSettings) = editor.editApps(SAVE) { it.copy(translate = change(it.translate)) }

    private fun AppSettings.toUi(a: ActionStatus) = TranslateUi(apps.translate, feature(Feature.Translate).enabled, a)

    companion object {
        const val SAVE = "Save Translate settings"
        const val PROVIDER_KIND = "translate"
    }
}
