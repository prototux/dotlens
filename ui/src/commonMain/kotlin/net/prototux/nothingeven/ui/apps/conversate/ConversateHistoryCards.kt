package net.prototux.nothingeven.ui.apps.conversate

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.apps.HistoryList
import net.prototux.nothingeven.ui.apps.TranscriptLines
import net.prototux.nothingeven.ui.apps.elapsed
import net.prototux.nothingeven.ui.apps.minutesLabel
import net.prototux.nothingeven.ui.common.NoticeBar
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.graph.ConversateSession
import net.prototux.nothingeven.ui.graph.Insights

@Composable
internal fun ConversateHistoryCards(model: ConversateHistoryModel) {
    val ui by model.state.collectAsState()
    NoticeBar(ui.actions, model::dismissNotice)
    val open = ui.history.open
    if (open != null) SessionCards(open, model)
    else HistoryList("Past sessions", ui.history, model::search, { it.title }, { "${minutesLabel(it.seconds)} · ${it.cues} cues" }, model::open)
}

@Composable
private fun SessionCards(s: ConversateSession, model: ConversateHistoryModel) {
    val id = s.summary.id
    SectionCard(s.summary.title) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = model::close) { Text("Back") }
            TextButton(onClick = { model.delete(id) }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
        }
        Text("Summary", style = MaterialTheme.typography.titleSmall)
        SupportingText(s.summaryText ?: "No summary (the LLM was not reachable, or the session was too short).")
    }
    s.insights?.let { InsightsCard(it) { model.actionItemsToQuickList(id) } }
    SectionCard("Cues") {
        if (s.cues.isEmpty()) SupportingText("No cue was shown.")
        val start = s.transcript.firstOrNull()?.at
        s.cues.forEach { c ->
            Text("[${elapsed(start, c.at)}] ${c.title}", style = MaterialTheme.typography.bodyLarge)
            val looked = c.dwellSeconds?.let { " · looked at for $it s" }.orEmpty()
            SupportingText("${c.kind}$looked: ${c.text}")
        }
    }
    SectionCard("Transcript") { TranscriptLines(s.transcript) }
}

@Composable
private fun InsightsCard(i: Insights, onActionItems: () -> Unit) {
    SectionCard("Insights") {
        Bullets("Topics", i.topics)
        Bullets("Open questions", i.questions)
        Bullets("Action items", i.actionItems)
        if (i.actionItems.isNotEmpty()) TextButton(onClick = onActionItems) { Text("Add action items to QuickList") }
        val ratio = i.talkRatio
        if (ratio == null) SupportingText("Talk ratio needs a speaker-separation provider.")
        else ratio.forEach { (who, share) -> Text("$who: ${(share * 100).toInt()} % of the talking", style = MaterialTheme.typography.bodyMedium) }
    }
}

@Composable
private fun Bullets(title: String, items: List<String>) {
    if (items.isEmpty()) return
    Text(title, style = MaterialTheme.typography.titleSmall)
    items.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
}
