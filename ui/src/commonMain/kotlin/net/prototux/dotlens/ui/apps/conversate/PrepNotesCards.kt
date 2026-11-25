package net.prototux.nothingeven.ui.apps.conversate

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.common.NoticeBar
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.graph.PrepNote
import net.prototux.nothingeven.ui.theme.ThemedOutlinedButton

@Composable
internal fun PrepNotesCards(model: PrepNotesModel) {
    val ui by model.state.collectAsState()
    NoticeBar(ui.actions, model::dismissNotice)
    val draft = ui.draft
    if (draft != null) PrepNoteEditor(draft, model) else PrepNoteList(ui, model)
    KnowledgeCard(ui, model)
}

@Composable
private fun PrepNoteList(ui: PrepNotesUi, model: PrepNotesModel) {
    SectionCard("Prep notes") {
        SupportingText("Pick one on the glasses before a conversation; its points guide the cues.")
        ThemedOutlinedButton(onClick = model::newNote) { Text("New prep note") }
        ui.notes.forEach { note ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(note.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                TextButton(onClick = { model.edit(note) }) { Text("Edit") }
            }
        }
    }
}

@Composable
private fun PrepNoteEditor(draft: PrepNote, model: PrepNotesModel) {
    SectionCard(if (draft.id == null) "New prep note" else "Edit prep note") {
        OutlinedTextField(draft.title, { model.changeDraft(it, draft.text) }, Modifier.fillMaxWidth(), label = { Text("Title") }, singleLine = true)
        OutlinedTextField(draft.text, { model.changeDraft(draft.title, it) }, Modifier.fillMaxWidth(), label = { Text("Notes") }, minLines = 6)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = model::save) { Text("Save") }
            TextButton(onClick = model::cancel) { Text("Cancel") }
            val id = draft.id
            if (id != null) TextButton(onClick = { model.delete(id) }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
private fun KnowledgeCard(ui: PrepNotesUi, model: PrepNotesModel) {
    SectionCard("Knowledge base") {
        SupportingText("Your files, prep notes and past sessions, searched on this device; cues cite what they used.")
        ThemedOutlinedButton(onClick = model::addFiles, enabled = !ui.actions.isRunning(PrepNotesModel.ADD_FILES)) { Text("Add files") }
        ui.knowledge.forEach { f ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(f.name, style = MaterialTheme.typography.bodyLarge)
                    val state = f.problem ?: if (f.indexed) "Indexed" else "Indexing…"
                    SupportingText("${size(f.bytes)} · $state", if (f.problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { model.removeFile(f.id) }) { Text("Remove") }
            }
        }
    }
}

private fun size(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> "${bytes / (1024 * 1024)} MB"
}
