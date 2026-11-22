package net.prototux.nothingeven.ui.evenai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.common.ChoiceButton
import net.prototux.nothingeven.ui.common.NoticeBar
import net.prototux.nothingeven.ui.common.ScreenColumn
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.model.EvenAiSettings
import net.prototux.nothingeven.ui.model.SuggestionSource
import net.prototux.nothingeven.ui.model.cleartextWarning

@Composable
fun EvenAiScreen(model: EvenAiModel) {
    val ui by model.state.collectAsState()
    ScreenColumn("Even AI") {
        NoticeBar(ui.actions, model::dismissNotice)
        if (!ui.enabled) SupportingText("Even AI is turned off in Settings > Features; the glasses get no answers.", MaterialTheme.colorScheme.error)
        BackendCard(ui, model)
        AskCard(ui.ask, model)
        GlassesCard(ui.settings, model)
        HistoryCard(ui.history, model)
    }
}

@Composable
private fun BackendCard(ui: EvenAiUi, model: EvenAiModel) {
    SectionCard("Who answers") {
        SupportingText("Endpoints, models and keys are set on the Providers screen.")
        ui.backends.forEach { b ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = ui.settings.backend == b.id, onClick = { model.setBackend(b.id) }, enabled = b.available)
                Column(Modifier.weight(1f)) {
                    Text(b.id.label, style = MaterialTheme.typography.bodyLarge)
                    SupportingText(b.id.help)
                    val r = b.readiness
                    when {
                        !b.available -> SupportingText("Not available in this build")
                        r != null -> SupportingText(r.detail, if (r.ready) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

@Composable
private fun GlassesCard(s: EvenAiSettings, model: EvenAiModel) {
    SectionCard("On the glasses") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Leave Even AI after", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            ChoiceButton("${s.autoExitSeconds} s", EvenAiSettings.AUTO_EXIT_CHOICES, { "$it s" }, model::setAutoExit)
        }
        SupportingText("The glasses close Even AI after this long without activity.")
        Text("Home screen suggestions from", style = MaterialTheme.typography.titleSmall)
        SuggestionSource.entries.forEach { source ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = source in s.suggestionSources, onCheckedChange = { model.setSuggestionSource(source, it) })
                Text(source.label, style = MaterialTheme.typography.bodyLarge)
            }
        }
        SupportingText("Suggestions are made on this device from the sources ticked; nothing leaves it.")
        SearchEngineField(s.searchEngineUrl, model)
    }
}

@Composable
private fun SearchEngineField(saved: String, model: EvenAiModel) {
    var url by remember(saved) { mutableStateOf(saved) }
    OutlinedTextField(
        value = url,
        onValueChange = { url = it },
        modifier = Modifier.fillMaxWidth(),
        label = { Text("Search engine") },
        placeholder = { Text("SearXNG URL, e.g. https://search.example") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        supportingText = { Text(cleartextWarning(url) ?: "Web search the assistant may use. Empty: no web search.") },
    )
    TextButton(onClick = { model.setSearchEngineUrl(url) }, enabled = url.trim() != saved) { Text("Save") }
}
