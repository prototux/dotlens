package net.prototux.nothingeven.ui.evenai

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.common.localTime
import net.prototux.nothingeven.ui.graph.AiSessionSummary
import kotlin.time.Clock
import kotlin.time.Instant

@Composable
internal fun HistoryCard(h: HistoryUi, model: EvenAiModel) {
    SectionCard("Conversations") {
        // Local state: echoing the model's flow back into the field would move the cursor while typing.
        var text by remember { mutableStateOf(h.query) }
        OutlinedTextField(
            value = text,
            onValueChange = {
                text = it
                model.search(it)
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Search questions and answers") },
            singleLine = true,
        )
        h.error?.let { SupportingText(it, MaterialTheme.colorScheme.error) }
        val open = h.open
        when {
            open != null -> OpenConversation(open, model)
            h.sessions.isEmpty() && h.error == null ->
                SupportingText(if (h.query.isBlank()) "No conversations yet." else "Nothing matches \"${h.query.trim()}\".")
            else -> h.sessions.forEachIndexed { i, s ->
                if (i > 0) HorizontalDivider()
                SessionRow(s) { model.openSession(s) }
            }
        }
    }
}

@Composable
private fun SessionRow(s: AiSessionSummary, onOpen: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(vertical = 4.dp)) {
        Text(s.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2)
        val backend = s.backend?.let { " · ${it.label}" }.orEmpty()
        SupportingText("${s.startedAt.short()} · ${s.turns} ${if (s.turns == 1) "turn" else "turns"}$backend")
    }
}

@Composable
private fun OpenConversation(open: OpenSession, model: EvenAiModel) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(open.summary.title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        TextButton(onClick = model::closeSession) { Text("Back") }
        TextButton(onClick = { model.deleteSession(open.summary.id) }) { Text("Delete") }
    }
    if (open.turns.isEmpty()) SupportingText("This conversation has no saved turns.")
    open.turns.forEach { t ->
        HorizontalDivider()
        SupportingText(t.at.short())
        Text(t.question, style = MaterialTheme.typography.titleSmall)
        Text(t.answer, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Local time to the minute, with the day when it is not today. */
private fun Instant.short(): String = localTime(this, Clock.System.now())
