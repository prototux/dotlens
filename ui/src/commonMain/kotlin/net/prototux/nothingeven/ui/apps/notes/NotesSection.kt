package net.prototux.nothingeven.ui.apps.notes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.apps.CalDavCard
import net.prototux.nothingeven.ui.apps.FeatureOffNote
import net.prototux.nothingeven.ui.common.NoticeBar
import net.prototux.nothingeven.ui.common.RadioOptions
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.graph.ConflictChoice
import net.prototux.nothingeven.ui.graph.NoteConflict
import net.prototux.nothingeven.ui.model.NotesBackendId

@Composable
fun NotesSection(model: NotesModel) {
    val ui by model.state.collectAsState()
    NoticeBar(ui.actions, model::dismissNotice)
    FeatureOffNote("Notes", ui.enabled)
    if (ui.conflicts.isNotEmpty()) ConflictsCard(ui.conflicts, model)
    SectionCard("Kept in") {
        RadioOptions(
            NotesBackendId.entries, ui.settings.backend, { it.label }, { it.help }, model::setBackend,
            disabledWhy = { if (it in ui.available) null else "Not available on this device" },
        )
    }
    when (ui.settings.backend) {
        NotesBackendId.MarkdownFolder -> FolderCard(ui, model)
        NotesBackendId.CalDavJournal -> CalDavCard("CalDAV account", ui.caldav, model.account, "A journal (VJOURNAL) collection; iCloud does not support journals.")
        NotesBackendId.Local -> Unit
    }
    NotesListCard(ui, model)
}

@Composable
private fun FolderCard(ui: NotesUi, model: NotesModel) {
    SectionCard("Folder") {
        SupportingText(ui.settings.folderLabel.ifEmpty { "No folder picked yet." })
        OutlinedButton(onClick = model::pickFolder, enabled = !ui.actions.isRunning(NotesModel.PICK)) {
            Text(if (ui.settings.folder.isEmpty()) "Pick a folder" else "Pick another folder")
        }
        SupportingText("A file changed here and elsewhere since the last sync shows up as a conflict above; nothing is overwritten.")
    }
}

@Composable
private fun NotesListCard(ui: NotesUi, model: NotesModel) {
    SectionCard("Notes") {
        ui.problem?.let { SupportingText(it, MaterialTheme.colorScheme.error) }
        if (ui.notes.isEmpty()) SupportingText("No notes yet. Notes made on the glasses appear here.")
        ui.notes.forEach { n -> Text(n.title + if (n.pinned) " (pinned)" else "", style = MaterialTheme.typography.bodyLarge) }
        TextButton(onClick = model::refresh, enabled = !ui.actions.isRunning(NotesModel.REFRESH)) { Text("Refresh") }
    }
}

@Composable
private fun ConflictsCard(conflicts: List<NoteConflict>, model: NotesModel) {
    SectionCard("Conflicts", container = MaterialTheme.colorScheme.errorContainer) {
        SupportingText("These notes changed here and on the back-end. Pick what to keep.", MaterialTheme.colorScheme.onErrorContainer)
        conflicts.forEachIndexed { i, c ->
            if (i > 0) HorizontalDivider()
            Text(c.title, style = MaterialTheme.typography.titleSmall)
            Text("Mine", style = MaterialTheme.typography.labelMedium)
            Text(c.mine, style = MaterialTheme.typography.bodyMedium, maxLines = PREVIEW_LINES)
            Text("Theirs", style = MaterialTheme.typography.labelMedium)
            Text(c.theirs, style = MaterialTheme.typography.bodyMedium, maxLines = PREVIEW_LINES)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ConflictChoice.entries.forEach { choice -> TextButton(onClick = { model.resolve(c.id, choice) }) { Text(choice.label) } }
            }
        }
    }
}

private const val PREVIEW_LINES = 6
