package net.prototux.nothingeven.ui.apps.teleprompt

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
import net.prototux.nothingeven.ui.apps.FeatureOffNote
import net.prototux.nothingeven.ui.common.ChoiceRow
import net.prototux.nothingeven.ui.common.EmptyState
import net.prototux.nothingeven.ui.common.Glyph
import net.prototux.nothingeven.ui.common.NoticeBar
import net.prototux.nothingeven.ui.common.RadioOptions
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.graph.Script
import net.prototux.nothingeven.ui.model.TelepromptMode
import net.prototux.nothingeven.ui.model.TelepromptSettings
import net.prototux.nothingeven.ui.model.readingMinutes
import net.prototux.nothingeven.ui.model.wordCount
import net.prototux.nothingeven.ui.theme.ThemedOutlinedButton

@Composable
fun TelepromptSection(model: TelepromptModel) {
    val ui by model.state.collectAsState()
    NoticeBar(ui.actions, model::dismissNotice)
    FeatureOffNote("Teleprompt", ui.enabled)
    SectionCard("Scrolling") {
        RadioOptions(TelepromptMode.entries, ui.settings.mode, { it.label }, { it.help }, model::setMode)
        ChoiceRow("Speed", "${ui.settings.wordsPerMinute} words/min", TelepromptSettings.SPEEDS, { "$it words/min" }, model::setSpeed)
    }
    val draft = ui.draft
    if (draft != null) ScriptEditor(draft, ui.settings.wordsPerMinute, model) else ScriptList(ui, model)
}

@Composable
private fun ScriptList(ui: TelepromptUi, model: TelepromptModel) {
    SectionCard("Scripts") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemedOutlinedButton(onClick = model::newScript) { Text("New script") }
            ThemedOutlinedButton(onClick = model::import, enabled = !ui.actions.isRunning(TelepromptModel.IMPORT)) { Text("Import files") }
            if (ui.showing != null) TextButton(onClick = model::stop) { Text("Stop on glasses") }
        }
        if (ui.scripts.isEmpty()) EmptyState("No scripts yet. Import .txt or .md files, or write one.", Glyph.Teleprompt)
        ui.scripts.forEach { row -> ScriptRowView(row, row.script.id == ui.showing, model) }
    }
}

@Composable
private fun ScriptRowView(row: ScriptRow, showing: Boolean, model: TelepromptModel) {
    val id = row.script.id ?: return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(row.script.title, style = MaterialTheme.typography.bodyLarge)
            SupportingText("${row.words} words · about ${row.minutes} min" + if (showing) " · on the glasses" else "")
        }
        TextButton(onClick = { model.start(id) }) { Text("Show") }
        TextButton(onClick = { model.edit(row.script) }) { Text("Edit") }
    }
}

@Composable
private fun ScriptEditor(draft: Script, wpm: Int, model: TelepromptModel) {
    SectionCard(if (draft.id == null) "New script" else "Edit script") {
        OutlinedTextField(draft.title, { model.changeDraft(it, draft.text) }, Modifier.fillMaxWidth(), label = { Text("Title") }, singleLine = true)
        OutlinedTextField(draft.text, { model.changeDraft(draft.title, it) }, Modifier.fillMaxWidth(), label = { Text("Text") }, minLines = 8)
        val words = wordCount(draft.text)
        SupportingText("$words words · about ${readingMinutes(words, wpm)} min at $wpm words/min")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = model::saveDraft) { Text("Save") }
            TextButton(onClick = model::cancelDraft) { Text("Cancel") }
            val id = draft.id
            if (id != null) TextButton(onClick = { model.delete(id) }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
        }
    }
}
