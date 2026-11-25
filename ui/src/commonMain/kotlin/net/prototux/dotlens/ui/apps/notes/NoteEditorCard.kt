package net.prototux.nothingeven.ui.apps.notes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.common.ActionStatus
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.common.SwitchRow
import net.prototux.nothingeven.ui.graph.NoteDraft
import net.prototux.nothingeven.ui.theme.ThemedButton

/** Writes or edits one note (Markdown as typed); the draft stays here until Save or Cancel. */
@Composable
internal fun NoteEditorCard(saved: NoteDraft, actions: ActionStatus, model: NotesModel) {
    var title by remember(saved) { mutableStateOf(saved.title) }
    var text by remember(saved) { mutableStateOf(saved.text) }
    var pinned by remember(saved) { mutableStateOf(saved.pinned) }
    var confirmDelete by remember(saved) { mutableStateOf(false) }
    val saving = actions.isRunning(NotesModel.SAVE_NOTE)
    SectionCard(if (saved.id == null) "New note" else "Edit note") {
        OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text("Title") }, singleLine = true)
        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().heightIn(min = 200.dp), label = { Text("Text") })
        SupportingText("Markdown works: the glasses show the text, the folder back-end keeps it as a .md file.")
        SwitchRow("Pinned", pinned, { pinned = it }, supporting = "Pinned notes come first on the glasses")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemedButton(onClick = { model.saveNote(NoteDraft(saved.id, title, text, pinned)) }, enabled = !saving) { Text(if (saving) "Saving…" else "Save") }
            TextButton(onClick = model::closeNote) { Text("Cancel") }
            val id = saved.id
            if (id != null) {
                // A second tap confirms: a deleted note is gone from the back-end too.
                TextButton(onClick = { if (confirmDelete) model.deleteNote(id) else confirmDelete = true }, enabled = !actions.isRunning(NotesModel.DELETE_NOTE)) {
                    Text(if (confirmDelete) "Delete for good" else "Delete", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}
