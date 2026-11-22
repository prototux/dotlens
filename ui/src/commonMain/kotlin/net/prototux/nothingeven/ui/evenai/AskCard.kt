package net.prototux.nothingeven.ui.evenai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.common.label
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.theme.ThemedButton

/** A typed question through the same pipeline as a spoken one; the answer shows here and on the glasses. */
@Composable
internal fun AskCard(ask: AskUi, model: EvenAiModel, title: String = "Try a question") {
    var question by remember { mutableStateOf("") }
    SectionCard(title) {
        SupportingText("Runs like a spoken question: shown on the glasses when connected, and saved to the history.")
        OutlinedTextField(question, { question = it }, Modifier.fillMaxWidth(), label = { Text("Question") }, enabled = !ask.running)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemedButton(onClick = { model.ask(question) }, enabled = !ask.running && question.isNotBlank()) {
                Text(if (ask.running) "Asking…" else "Ask")
            }
            if (ask.running) TextButton(onClick = model::cancelAsk) { Text("Cancel") }
        }
        if (ask.question.isNotEmpty()) AskResult(ask)
    }
}

@Composable
private fun AskResult(ask: AskUi) {
    Text(ask.question, style = MaterialTheme.typography.titleSmall)
    ask.steps.forEach { SupportingText("· $it") }
    if (ask.reply.isNotEmpty()) Text(ask.reply, style = MaterialTheme.typography.bodyMedium)
    ask.result?.let { r ->
        val color = if (r is Outcome.Ok) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
        SupportingText(r.label(), color)
    }
}
