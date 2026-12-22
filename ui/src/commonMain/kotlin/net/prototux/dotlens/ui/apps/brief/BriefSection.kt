package net.prototux.dotlens.ui.apps.brief

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import net.prototux.dotlens.core.features.brief.Brief
import net.prototux.dotlens.core.features.brief.BriefAsk
import net.prototux.dotlens.ui.common.ChoiceRow
import net.prototux.dotlens.ui.common.NoticeBar
import net.prototux.dotlens.ui.common.SectionCard
import net.prototux.dotlens.ui.common.SupportingText
import net.prototux.dotlens.ui.common.SwitchRow
import net.prototux.dotlens.ui.model.BriefSettings
import net.prototux.dotlens.ui.model.Languages
import net.prototux.dotlens.ui.providers.ProviderLinkCard

@Composable
fun BriefSection(model: BriefModel) {
    val ui by model.state.collectAsState()
    NoticeBar(ui.actions, model::dismissNotice)
    SectionCard("Live brief") {
        SupportingText(ABOUT)
        SwitchRow("Use Live brief", ui.enabled, model::setEnabled, supporting = "An experiment beside Conversate, which stays as it is")
        if (ui.enabled) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (ui.talk.running) {
                    TextButton(onClick = model::stop) { Text("Stop") }
                    TextButton(onClick = { model.ask(BriefAsk.Answer) }) { Text("Suggest an answer") }
                    TextButton(onClick = { model.ask(BriefAsk.Recap) }) { Text("Recap") }
                } else {
                    TextButton(onClick = model::start) { Text("Start on the glasses") }
                }
            }
        }
        ui.talk.problem?.let { SupportingText(it.replaceFirstChar(Char::uppercase), MaterialTheme.colorScheme.error) }
    }
    if (ui.talk.running || !ui.talk.brief.isEmpty) TalkCard(ui)
    SectionCard("Settings") {
        ChoiceRow("Spoken language", Languages.label(ui.settings.language), listOf(Languages.AUTO) + Languages.ALL.map { it.code }, Languages::label, model::setLanguage)
        ChoiceRow("Update the brief every", seconds(ui.settings.intervalSeconds), BriefSettings.INTERVALS, ::seconds, model::setInterval)
        SwitchRow("Save each talk to Notes", ui.settings.saveToNotes, model::setSaveToNotes, supporting = "Otherwise the words are gone when the talk ends")
    }
    ProviderLinkCard(model.providers, "Your speech-to-text provider hears the talk; your language model keeps the brief. What is said goes to both.")
}

@Composable
private fun TalkCard(ui: BriefUi) {
    SectionCard(if (ui.talk.running) "On the glasses now" else "Last talk") {
        ui.talk.help?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
        val b = ui.talk.brief
        if (b.isEmpty) SupportingText("Listening. ${ui.talk.heard} sentences heard so far.") else BriefLines(b)
    }
}

@Composable
private fun BriefLines(b: Brief) {
    if (b.topic.isNotEmpty()) Text(b.topic, style = MaterialTheme.typography.titleMedium)
    for ((label, items) in listOf("Open questions" to b.questions, "Promises" to b.promises, "Names and numbers" to b.facts)) {
        if (items.isEmpty()) continue
        SupportingText(label)
        items.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
    }
}

private fun seconds(s: Int) = "$s seconds"

private const val ABOUT = "A steady page with the topic, open questions, promises, names and numbers. Nothing pops up. On the glasses, " +
    "tap (G1: right side) for a suggested answer, swipe back (G1: tap the left side) for a recap, double-tap to end."
