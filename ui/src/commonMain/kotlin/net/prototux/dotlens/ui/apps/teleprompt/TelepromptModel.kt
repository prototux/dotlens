package net.prototux.nothingeven.ui.apps.teleprompt

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import net.prototux.nothingeven.ui.apps.editApps
import net.prototux.nothingeven.ui.apps.refused
import net.prototux.nothingeven.ui.common.ActionStatus
import net.prototux.nothingeven.ui.common.ActionTracker
import net.prototux.nothingeven.ui.common.SettingsEditor
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.Script
import net.prototux.nothingeven.ui.model.Feature
import net.prototux.nothingeven.ui.model.TelepromptMode
import net.prototux.nothingeven.ui.model.TelepromptSettings
import net.prototux.nothingeven.ui.model.readingMinutes
import net.prototux.nothingeven.ui.model.wordCount

/** A script in the list, with its reading time at the saved speed. */
data class ScriptRow(val script: Script, val words: Int, val minutes: Int)

data class TelepromptUi(
    val settings: TelepromptSettings = TelepromptSettings(),
    val enabled: Boolean = true,
    val scripts: List<ScriptRow> = emptyList(),
    /** The script being edited (new when its id is null), else null. */
    val draft: Script? = null,
    /** Id of the script on the glasses. */
    val showing: String? = null,
    val actions: ActionStatus = ActionStatus(),
)

/** Teleprompt: scripts (list, editor, import), the mode and the auto-scroll speed, start and stop on the glasses. */
class TelepromptModel(graph: AppGraph, scope: CoroutineScope) {
    private val actions = ActionTracker(scope)
    private val editor = SettingsEditor(graph.settings, actions, scope)
    private val backend = graph.apps.teleprompt
    private val draft = MutableStateFlow<Script?>(null)

    val state: StateFlow<TelepromptUi> =
        combine(graph.settings.settings, backend.scripts, draft, backend.showing, actions.status) { s, scripts, d, showing, a ->
            val t = s.apps.teleprompt
            TelepromptUi(
                settings = t,
                enabled = s.feature(Feature.Teleprompt).enabled,
                scripts = scripts.map { sc -> wordCount(sc.text).let { w -> ScriptRow(sc, w, readingMinutes(w, t.wordsPerMinute)) } },
                draft = d,
                showing = showing,
                actions = a,
            )
        }.stateIn(scope, SharingStarted.Eagerly, TelepromptUi(graph.settings.settings.value.apps.teleprompt))

    fun setMode(mode: TelepromptMode) = edit { it.copy(mode = mode) }

    fun setSpeed(wpm: Int) {
        if (wpm in TelepromptSettings.SPEEDS) edit { it.copy(wordsPerMinute = wpm) }
    }

    fun newScript() {
        draft.value = Script(id = null, title = "", text = "")
    }

    fun edit(script: Script) {
        draft.value = script
    }

    fun changeDraft(title: String, text: String) = draft.update { it?.copy(title = title, text = text) }

    fun cancelDraft() {
        draft.value = null
    }

    /** A script needs text; an empty title becomes its first line. */
    fun saveDraft() {
        val d = draft.value ?: return
        if (actions.refused(SAVE_SCRIPT, if (d.text.isBlank()) "The script is empty" else null)) return
        val script = d.copy(title = d.title.trim().ifEmpty { d.text.trim().lineSequence().first().take(TITLE_CHARS) })
        actions.run(SAVE_SCRIPT) { backend.save(script).also { if (it is Outcome.Ok) draft.value = null } }
    }

    fun delete(id: String) = actions.run(DELETE) {
        backend.delete(id).also { if (it is Outcome.Ok) draft.update { d -> d?.takeUnless { d.id == id } } }
    }

    fun import() = actions.run(IMPORT) { backend.import() }

    fun start(id: String) {
        if (actions.refused(START, if (!state.value.enabled) "Teleprompt is turned off in Settings > Features" else null)) return
        actions.run(START) { backend.start(id) }
    }

    fun stop() = actions.run(STOP) { backend.stop() }

    fun dismissNotice() = actions.dismiss()

    private fun edit(change: (TelepromptSettings) -> TelepromptSettings) = editor.editApps(SAVE) { it.copy(teleprompt = change(it.teleprompt)) }

    companion object {
        const val SAVE = "Save Teleprompt settings"
        const val SAVE_SCRIPT = "Save script"
        const val DELETE = "Delete script"
        const val IMPORT = "Import scripts"
        const val START = "Show on the glasses"
        const val STOP = "Stop Teleprompt"
        private const val TITLE_CHARS = 40
    }
}
