package net.prototux.nothingeven.ui.apps.transcribe

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.apps.FeatureOffNote
import net.prototux.nothingeven.ui.apps.HistoryList
import net.prototux.nothingeven.ui.apps.TranscriptLines
import net.prototux.nothingeven.ui.apps.minutesLabel
import net.prototux.nothingeven.ui.common.ChoiceRow
import net.prototux.nothingeven.ui.common.NoticeBar
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.common.SwitchRow
import net.prototux.nothingeven.ui.graph.Transcript
import net.prototux.nothingeven.ui.model.Languages
import net.prototux.nothingeven.ui.providers.ProviderLinkCard

@Composable
fun TranscribeSection(model: TranscribeModel) {
    val ui by model.state.collectAsState()
    NoticeBar(ui.actions, model::dismissNotice)
    FeatureOffNote("Transcribe", ui.enabled)
    SectionCard("Transcribe") {
        ChoiceRow("Spoken language", Languages.label(ui.settings.language), listOf(Languages.AUTO) + Languages.ALL.map { it.code }, Languages::label, model::setLanguage)
        SwitchRow("Save each transcript to Notes", ui.settings.saveToNotes, model::setSaveToNotes)
    }
    val open = ui.history.open
    if (!ui.keepsHistory) SectionCard("Past transcripts") { SupportingText(NO_HISTORY) }
    else if (open != null) TranscriptCard(open, model)
    else HistoryList("Past transcripts", ui.history, model::search, { it.title }, { "${minutesLabel(it.seconds)} · ${it.words} words" }, model::open)
    ProviderLinkCard(model.providers, "Your speech-to-text provider writes the transcript.")
}

@Composable
private fun TranscriptCard(t: Transcript, model: TranscribeModel) {
    SectionCard(t.summary.title) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = model::close) { Text("Back") }
            TextButton(onClick = { model.exportToNotes(t.summary.id) }) { Text("Save to Notes") }
            TextButton(onClick = { model.delete(t.summary.id) }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
        }
        TranscriptLines(t.lines)
    }
}

private const val NO_HISTORY = "This build keeps no transcripts of its own yet. Turn on \"Save each transcript to Notes\" " +
    "to keep them; they are then on the Notes screen."
