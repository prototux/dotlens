package net.prototux.dotlens.ui.apps.transcribe

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import net.prototux.dotlens.ui.apps.FeatureOffNote
import net.prototux.dotlens.ui.apps.HistoryList
import net.prototux.dotlens.ui.apps.TranscriptLines
import net.prototux.dotlens.ui.apps.minutesLabel
import net.prototux.dotlens.ui.common.ChoiceRow
import net.prototux.dotlens.ui.common.NoticeBar
import net.prototux.dotlens.ui.common.SectionCard
import net.prototux.dotlens.ui.common.SupportingText
import net.prototux.dotlens.ui.common.SwitchRow
import net.prototux.dotlens.ui.graph.Transcript
import net.prototux.dotlens.ui.model.Languages
import net.prototux.dotlens.ui.providers.ProviderLinkCard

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

private const val NO_HISTORY = "Transcripts are not kept here. Turn on \"Save each transcript to Notes\" " +
    "to keep them; they are then on the Notes screen."
