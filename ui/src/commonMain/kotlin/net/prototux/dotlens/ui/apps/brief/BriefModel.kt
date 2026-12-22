package net.prototux.dotlens.ui.apps.brief

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import net.prototux.dotlens.core.features.brief.BriefAsk
import net.prototux.dotlens.core.features.brief.BriefState
import net.prototux.dotlens.ui.apps.editApps
import net.prototux.dotlens.ui.apps.refused
import net.prototux.dotlens.ui.common.ActionStatus
import net.prototux.dotlens.ui.common.ActionTracker
import net.prototux.dotlens.ui.common.SettingsEditor
import net.prototux.dotlens.ui.graph.AppGraph
import net.prototux.dotlens.ui.graph.SessionApp
import net.prototux.dotlens.ui.model.BriefSettings
import net.prototux.dotlens.ui.model.Feature
import net.prototux.dotlens.ui.model.Languages
import net.prototux.dotlens.ui.providers.ProvidersModel

data class BriefUi(
    val settings: BriefSettings = BriefSettings(),
    val enabled: Boolean = false,
    val talk: BriefState = BriefState(),
    val actions: ActionStatus = ActionStatus(),
)

/** The live brief: its switch and settings, and the running talk with the same help a tap gives. */
class BriefModel(graph: AppGraph, scope: CoroutineScope) {
    private val actions = ActionTracker(scope)
    private val editor = SettingsEditor(graph.settings, actions, scope)
    private val backend = graph.apps.brief
    private val sessions = graph.apps.sessions

    val providers = ProvidersModel(graph, scope, listOf("llm", "stt"))

    val state: StateFlow<BriefUi> = combine(graph.settings.settings, backend.state, actions.status) { s, talk, a ->
        BriefUi(s.apps.brief, s.feature(Feature.Brief).enabled, talk, a)
    }.stateIn(scope, SharingStarted.Eagerly, BriefUi())

    fun setEnabled(on: Boolean) = editor.edit(SAVE) { it.withFeature(Feature.Brief) { f -> f.copy(enabled = on) } }

    fun setLanguage(code: String) {
        val known = code == Languages.AUTO || Languages.ALL.any { it.code == code }
        if (actions.refused(SAVE, if (known) null else "Unknown language $code")) return
        edit { it.copy(language = code) }
    }

    fun setInterval(seconds: Int) = edit { it.copy(intervalSeconds = seconds) }

    fun setSaveToNotes(on: Boolean) = edit { it.copy(saveToNotes = on) }

    fun start() = actions.run(START) { sessions.start(SessionApp.Brief) }

    fun stop() = actions.run(STOP) { sessions.stop(SessionApp.Brief) }

    fun ask(what: BriefAsk) = actions.run(ASK) { backend.ask(what) }

    fun dismissNotice() = actions.dismiss()

    private fun edit(change: (BriefSettings) -> BriefSettings) = editor.editApps(SAVE) { it.copy(brief = change(it.brief)) }

    companion object {
        const val SAVE = "Save Live brief settings"
        const val START = "Start Live brief"
        const val STOP = "Stop Live brief"
        const val ASK = "Ask for help"
    }
}
