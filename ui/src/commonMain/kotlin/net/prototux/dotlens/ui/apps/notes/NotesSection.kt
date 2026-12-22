package net.prototux.dotlens.ui.apps.notes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import net.prototux.dotlens.ui.apps.FeatureOffNote
import net.prototux.dotlens.ui.common.EmptyState
import net.prototux.dotlens.ui.common.ErrorState
import net.prototux.dotlens.ui.common.Glyph
import net.prototux.dotlens.ui.common.NoticeBar
import net.prototux.dotlens.ui.common.RadioOptions
import net.prototux.dotlens.ui.common.SectionCard
import net.prototux.dotlens.ui.common.SupportingText
import net.prototux.dotlens.ui.graph.ConflictChoice
import net.prototux.dotlens.ui.graph.NoteConflict
import net.prototux.dotlens.ui.graph.UnsyncedChoice
import net.prototux.dotlens.ui.graph.UnsyncedNote
import net.prototux.dotlens.ui.model.NotesBackendId
import net.prototux.dotlens.ui.providers.ProviderLinkCard
import net.prototux.dotlens.ui.theme.ThemedButton
import net.prototux.dotlens.ui.theme.ThemedOutlinedButton

@Composable
fun NotesSection(model: NotesModel) {
    val ui by model.state.collectAsState()
    NoticeBar(ui.actions, model::dismissNotice)
    FeatureOffNote("Notes", ui.enabled)
    ui.editor?.let {
        NoteEditorCard(it, ui.actions, model)
        return
    }
    if (ui.unsynced.isNotEmpty()) UnsyncedCard(ui.unsynced, ui.actions.isRunning(NotesModel.SEND_AGAIN) || ui.actions.isRunning(NotesModel.CHOOSE), model)
    if (ui.conflicts.isNotEmpty()) ConflictsCard(ui.conflicts, ui.openConflict, model)
    if (ui.canDictate) DictationCard(ui.dictation, model)
    NotesListCard(ui, model)
    SectionCard("Kept in") {
        RadioOptions(
            NotesBackendId.entries, ui.settings.backend, { it.label }, { it.help }, model::setBackend,
            disabledWhy = { if (it in ui.available) null else "Not available on this device" },
        )
    }
    when (ui.settings.backend) {
        NotesBackendId.MarkdownFolder -> FolderCard(ui, model)
        NotesBackendId.CalDavJournal -> ProviderLinkCard(model.caldav, "Notes are kept as journal entries in your CalDAV account. iCloud does not support journals.")
        NotesBackendId.Local -> Unit
    }
}

/** [text] null: no dictation runs. */
@Composable
private fun DictationCard(text: String?, model: NotesModel) {
    SectionCard("On the glasses") {
        SupportingText("The dashboard shows your first four notes. Hold the right touch bar to record a note; it is written down once the phone is near.")
        if (text != null) Text(text.ifEmpty { "Listening…" })
        ThemedButton(onClick = { if (text == null) model.startDictation() else model.finishDictation() }) {
            Text(if (text == null) "Dictate a note" else "Finish and save")
        }
    }
}

@Composable
private fun FolderCard(ui: NotesUi, model: NotesModel) {
    SectionCard("Folder") {
        SupportingText(ui.settings.folderLabel.ifEmpty { "No folder picked yet." })
        ThemedOutlinedButton(onClick = model::pickFolder, enabled = !ui.actions.isRunning(NotesModel.PICK)) {
            Text(if (ui.settings.folder.isEmpty()) "Pick a folder" else "Pick another folder")
        }
        SupportingText("A file changed here and elsewhere since the last sync shows up as a conflict above; nothing is overwritten.")
    }
}

@Composable
private fun NotesListCard(ui: NotesUi, model: NotesModel) {
    SectionCard("Notes") {
        ui.problem?.let { ErrorState(it, "Try again", model::refresh) }
        if (ui.notes.isEmpty() && ui.problem == null) EmptyState("No notes yet. Notes made on the glasses appear here.", Glyph.Notes)
        ui.notes.forEach { n ->
            TextButton(onClick = { model.openNote(n.id) }, Modifier.fillMaxWidth()) {
                Text(n.title.ifBlank { "Untitled" } + if (n.pinned) "  (pinned)" else "", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemedButton(onClick = model::newNote) { Text("New note") }
            TextButton(onClick = model::refresh, enabled = !ui.actions.isRunning(NotesModel.REFRESH)) { Text("Refresh") }
        }
    }
}

/** D40: what the back-end refused stays here, with the reason and a way to send it again. */
@Composable
private fun UnsyncedCard(notes: List<UnsyncedNote>, sending: Boolean, model: NotesModel) {
    SectionCard("Not synced (${notes.size})", container = MaterialTheme.colorScheme.secondaryContainer) {
        val on = MaterialTheme.colorScheme.onSecondaryContainer
        SupportingText("Your notes back-end refused these, so they are kept on this device. They are sent again by themselves once it answers.", on)
        notes.forEachIndexed { i, n ->
            if (i > 0) HorizontalDivider()
            UnsyncedRow(n, sending, model)
        }
        if (notes.count { it.theirs == null } > 1) ThemedOutlinedButton(onClick = model::sendAllAgain, enabled = !sending) { Text("Send all again") }
    }
}

@Composable
private fun UnsyncedRow(n: UnsyncedNote, sending: Boolean, model: NotesModel) {
    val on = MaterialTheme.colorScheme.onSecondaryContainer
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(n.title.ifBlank { "Untitled" }, style = MaterialTheme.typography.bodyLarge, color = on)
            val tries = if (n.attempts > 1) "${n.attempts} tries" else null
            SupportingText(listOfNotNull(n.savedAt?.let { "kept $it" }, tries, n.why).joinToString(" · "), on)
        }
        if (n.theirs == null) TextButton(onClick = { model.sendAgain(n.id) }, enabled = !sending) { Text("Send again") }
    }
    val theirs = n.theirs ?: return
    // The back-end has a note of that title with another text: both are shown, the user picks.
    Text("This device", style = MaterialTheme.typography.labelMedium, color = on)
    Text(n.text.ifEmpty { "(empty)" }, style = MaterialTheme.typography.bodyMedium, color = on)
    Text("Already on the back-end", style = MaterialTheme.typography.labelMedium, color = on)
    Text(theirs.ifEmpty { "(empty)" }, style = MaterialTheme.typography.bodyMedium, color = on)
    UnsyncedChoice.entries.forEach { c ->
        TextButton(onClick = { model.choose(n.id, c) }, enabled = !sending) { Text(c.label, color = on) }
    }
}

/** Never merged silently: the list names them, a tap shows both copies in full before the choice. */
@Composable
private fun ConflictsCard(conflicts: List<NoteConflict>, open: String?, model: NotesModel) {
    SectionCard("Conflicts (${conflicts.size})", container = MaterialTheme.colorScheme.errorContainer) {
        val on = MaterialTheme.colorScheme.onErrorContainer
        SupportingText("These notes changed here and on the back-end. Nothing was overwritten: pick what to keep.", on)
        conflicts.forEachIndexed { i, c ->
            if (i > 0) HorizontalDivider()
            Text(c.title.ifBlank { "Untitled" }, style = MaterialTheme.typography.titleSmall, color = on)
            if (c.id == open) ConflictDetail(c, model) else TextButton(onClick = { model.showConflict(c.id) }) { Text("Compare") }
        }
    }
}

@Composable
private fun ConflictDetail(c: NoteConflict, model: NotesModel) {
    val on = MaterialTheme.colorScheme.onErrorContainer
    Copy("This device", c.mineAt?.toString(), c.mine)
    Copy("Back-end", c.theirsAt?.toString(), c.theirs)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        ConflictChoice.entries.forEach { choice -> TextButton(onClick = { model.resolve(c.id, choice) }) { Text(choice.label, color = on) } }
    }
    TextButton(onClick = { model.showConflict(null) }) { Text("Close", color = on) }
}

@Composable
private fun Copy(label: String, at: String?, text: String) {
    val on = MaterialTheme.colorScheme.onErrorContainer
    Text(listOfNotNull(label, at).joinToString(" · "), style = MaterialTheme.typography.labelMedium, color = on)
    Text(text.ifEmpty { "(empty)" }, Modifier.heightIn(min = 24.dp), style = MaterialTheme.typography.bodyMedium, color = on)
}
