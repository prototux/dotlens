package net.prototux.nothingeven.ui.apps.conversate

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import net.prototux.nothingeven.ui.apps.refused
import net.prototux.nothingeven.ui.common.ActionStatus
import net.prototux.nothingeven.ui.common.ActionTracker
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.KnowledgeFile
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.PrepNote

data class PrepNotesUi(
    val notes: List<PrepNote> = emptyList(),
    /** The note being edited (new when its id is null), else null. */
    val draft: PrepNote? = null,
    val knowledge: List<KnowledgeFile> = emptyList(),
    val actions: ActionStatus = ActionStatus(),
)

/** Conversate's prep notes (picked on the glasses before a session) and knowledge-base files. */
class PrepNotesModel(graph: AppGraph, scope: CoroutineScope) {
    private val actions = ActionTracker(scope)
    private val backend = graph.apps.conversate
    private val draft = MutableStateFlow<PrepNote?>(null)

    val state: StateFlow<PrepNotesUi> = combine(backend.prepNotes, draft, backend.knowledge, actions.status) { n, d, k, a -> PrepNotesUi(n, d, k, a) }
        .stateIn(scope, SharingStarted.Eagerly, PrepNotesUi())

    fun newNote() {
        draft.value = PrepNote(id = null, title = "", text = "")
    }

    fun edit(note: PrepNote) {
        draft.value = note
    }

    fun changeDraft(title: String, text: String) = draft.update { it?.copy(title = title, text = text) }

    fun cancel() {
        draft.value = null
    }

    /** A note needs a title (the glasses' picker lists titles) and some text. */
    fun save() {
        val d = draft.value ?: return
        val problem = when {
            d.title.isBlank() -> "Give the note a title: the glasses list notes by title"
            d.text.isBlank() -> "The note is empty"
            else -> null
        }
        if (actions.refused(SAVE, problem)) return
        actions.run(SAVE) { backend.savePrepNote(d.copy(title = d.title.trim())).also { if (it is Outcome.Ok) draft.value = null } }
    }

    fun delete(id: String) = actions.run(DELETE) {
        backend.deletePrepNote(id).also { if (it is Outcome.Ok) draft.update { d -> d?.takeUnless { d.id == id } } }
    }

    fun addFiles() = actions.run(ADD_FILES) { backend.addKnowledgeFiles() }

    fun removeFile(id: String) = actions.run(REMOVE_FILE) { backend.removeKnowledgeFile(id) }

    fun dismissNotice() = actions.dismiss()

    companion object {
        const val SAVE = "Save prep note"
        const val DELETE = "Delete prep note"
        const val ADD_FILES = "Add files"
        const val REMOVE_FILE = "Remove file"
    }
}
