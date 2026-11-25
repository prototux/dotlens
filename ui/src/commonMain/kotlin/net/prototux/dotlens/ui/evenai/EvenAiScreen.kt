package net.prototux.nothingeven.ui.evenai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.common.ChoiceButton
import net.prototux.nothingeven.ui.common.NoticeBar
import net.prototux.nothingeven.ui.common.ScreenColumn
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.model.EvenAiSettings
import net.prototux.nothingeven.ui.model.SuggestionSource
import net.prototux.nothingeven.ui.providers.ProviderLinkCard

@Composable
fun EvenAiScreen(model: EvenAiModel) {
    val ui by model.state.collectAsState()
    ScreenColumn("Even AI") {
        NoticeBar(ui.actions, model::dismissNotice)
        if (!ui.enabled) SupportingText("Even AI is turned off in Settings > Features; the glasses get no answers.", MaterialTheme.colorScheme.error)
        BackendCard(ui, model)
        ProviderLinkCard(model.providers, "Speech to text hears the question, the language model answers, text to speech reads it out; web search and the lapin server when set up.")
        AskCard(ui.ask, model)
        GlassesCard(ui.settings, model)
        HistoryCard(ui.history, model)
    }
}

@Composable
private fun BackendCard(ui: EvenAiUi, model: EvenAiModel) {
    SectionCard("Who answers") {
        ui.backends.forEach { b ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = ui.settings.backend == b.id, onClick = { model.setBackend(b.id) }, enabled = b.available)
                Column(Modifier.weight(1f)) {
                    Text(b.id.label, style = MaterialTheme.typography.bodyLarge)
                    SupportingText(b.id.help)
                    val r = b.readiness
                    when {
                        !b.available -> SupportingText("Not available in this version")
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
        LegacySearchUrl(s.searchEngineUrl, model)
    }
}

/**
 * D41: web search is the Search provider. A URL typed here before P6 still overrides it, so it is shown until the
 * user removes it.
 */
@Composable
private fun LegacySearchUrl(saved: String, model: EvenAiModel) {
    if (saved.isBlank()) return
    Text("Search engine override", style = MaterialTheme.typography.titleSmall)
    SupportingText("$saved is used instead of your Search provider. Web search is now set up on the Providers screen.")
    TextButton(onClick = { model.setSearchEngineUrl("") }) { Text("Use the Search provider") }
}
