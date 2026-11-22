package net.prototux.nothingeven.ui.apps.notes

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import net.prototux.nothingeven.ui.apps.CalDavAccountEditor
import net.prototux.nothingeven.ui.apps.CalDavUi
import net.prototux.nothingeven.ui.apps.editApps
import net.prototux.nothingeven.ui.apps.refused
import net.prototux.nothingeven.ui.common.ActionStatus
import net.prototux.nothingeven.ui.common.ActionTracker
import net.prototux.nothingeven.ui.common.SettingsEditor
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.AppSecret
import net.prototux.nothingeven.ui.graph.ConflictChoice
import net.prototux.nothingeven.ui.graph.Loaded
import net.prototux.nothingeven.ui.graph.NoteConflict
import net.prototux.nothingeven.ui.graph.NoteSummary
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.model.Feature
import net.prototux.nothingeven.ui.model.NotesBackendId
import net.prototux.nothingeven.ui.model.NotesSettings

data class NotesUi(
    val settings: NotesSettings = NotesSettings(),
    val enabled: Boolean = true,
    val available: Set<NotesBackendId> = setOf(NotesBackendId.Local),
    val notes: List<NoteSummary> = emptyList(),
    val conflicts: List<NoteConflict> = emptyList(),
    val problem: String? = null,
    val caldav: CalDavUi = CalDavUi(),
    val actions: ActionStatus = ActionStatus(),
)

/** Notes: the back-end (D29) with its folder or account, the notes list and the sync conflicts to settle. */
class NotesModel(graph: AppGraph, scope: CoroutineScope) {
    private val actions = ActionTracker(scope)
    private val editor = SettingsEditor(graph.settings, actions, scope)
    private val backend = graph.apps.notes
    private val secrets = graph.apps.secrets

    val account = CalDavAccountEditor(
        actions, secrets, AppSecret.NotesPassword,
        current = { graph.settings.settings.value.apps.notes.account },
        save = { change -> edit(CalDavAccountEditor.SAVE) { it.copy(account = change(it.account)) } },
        test = backend::testAccount,
    )

    private data class Data(
        val notes: List<NoteSummary>,
        val conflicts: List<NoteConflict>,
        val problem: String?,
        val stored: Set<AppSecret>,
        val test: Outcome?,
    )

    private val data = combine(backend.notes, backend.conflicts, backend.problem, secrets.stored, account.testResult) { n, c, p, st, r ->
        Data(n, c, p, st, r)
    }

    val state: StateFlow<NotesUi> = combine(graph.settings.settings, data, actions.status) { s, d, a ->
        val n = s.apps.notes
        NotesUi(
            settings = n,
            enabled = s.feature(Feature.Notes).enabled,
            available = backend.backends,
            notes = d.notes,
            conflicts = d.conflicts,
            problem = d.problem,
            caldav = account.ui(n.account, d.stored, a.isRunning(CalDavAccountEditor.TEST), d.test),
            actions = a,
        )
    }.stateIn(scope, SharingStarted.Eagerly, NotesUi(graph.settings.settings.value.apps.notes, available = backend.backends))

    /** A Markdown folder back-end needs a folder: picking it without one opens the picker first. */
    fun setBackend(id: NotesBackendId) {
        if (actions.refused(SAVE, if (id !in backend.backends) "${id.label} is not available on this device" else null)) return
        edit(SAVE) { it.copy(backend = id) }
        if (id == NotesBackendId.MarkdownFolder && state.value.settings.folder.isEmpty()) pickFolder()
    }

    /** The platform's folder picker; the choice is saved, a cancelled pick changes nothing. */
    fun pickFolder() = actions.run(PICK) {
        when (val r = backend.pickFolder()) {
            is Loaded.Failed -> r.outcome
            is Loaded.Ok -> {
                edit(SAVE) { it.copy(folder = r.value.location) }
                Outcome.Ok(r.value.label)
            }
        }
    }

    fun resolve(conflictId: String, choice: ConflictChoice) = actions.run(RESOLVE) { backend.resolve(conflictId, choice) }

    fun refresh() = actions.run(REFRESH) { backend.refresh() }

    fun dismissNotice() = actions.dismiss()

    private fun edit(name: String, change: (NotesSettings) -> NotesSettings) = editor.editApps(name) { it.copy(notes = change(it.notes)) }

    companion object {
        const val SAVE = "Save Notes settings"
        const val PICK = "Pick the notes folder"
        const val RESOLVE = "Settle conflict"
        const val REFRESH = "Refresh notes"
    }
}
