package net.prototux.nothingeven.ui.apps.conversate

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.apps.ConversateModels
import net.prototux.nothingeven.ui.apps.FeatureOffNote
import net.prototux.nothingeven.ui.common.ChoiceRow
import net.prototux.nothingeven.ui.common.NoticeBar
import net.prototux.nothingeven.ui.common.OutcomeLine
import net.prototux.nothingeven.ui.common.RadioOptions
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.common.SwitchRow
import net.prototux.nothingeven.ui.graph.EvalReport
import net.prototux.nothingeven.ui.model.ConversateSettings
import net.prototux.nothingeven.ui.model.DecisionBackendId
import net.prototux.nothingeven.ui.providers.ProviderCards

/** Conversate's settings, prep notes and knowledge base, past sessions and the eval runner. */
@Composable
fun ConversateSection(models: ConversateModels) {
    val ui by models.settings.state.collectAsState()
    NoticeBar(ui.actions, models.settings::dismissNotice)
    FeatureOffNote("Conversate", ui.enabled)
    DecisionCard(ui, models.settings)
    CuesCard(ui.settings, models.settings)
    PrepNotesCards(models.prep)
    ConversateHistoryCards(models.history)
    EvalCard(ui, models.settings)
    val d by models.settings.diarisationProviders.state.collectAsState()
    ProviderCards(d, models.settings.diarisationProviders)
}

@Composable
private fun DecisionCard(ui: ConversateUi, model: ConversateModel) {
    SectionCard("Who decides when to show a cue") {
        SupportingText("Captions always run; this only decides which moments are worth a card. The card's text comes from your LLM (Providers screen).")
        val byId = ui.backends.associateBy { it.id }
        RadioOptions(DecisionBackendId.entries, ui.settings.decision, { it.label }, { id ->
            listOfNotNull(id.help, byId[id]?.readiness?.detail).joinToString("\n")
        }, model::setDecision)
        val picked = ui.settings.decision
        if (picked.leavesDevice) SupportingText("What is said near you is sent to ${picked.label}'s servers.", MaterialTheme.colorScheme.error)
        if (picked == DecisionBackendId.Laya) ui.layaWarning?.let { SupportingText(it, MaterialTheme.colorScheme.error) }
    }
    if (ui.settings.decision != DecisionBackendId.Rules) {
        val p by model.decisionProviders.state.collectAsState()
        NoticeBar(p.actions, model.decisionProviders::dismissNotice)
        ProviderCards(p, model.decisionProviders)
    }
}

@Composable
private fun CuesCard(s: ConversateSettings, model: ConversateModel) {
    SectionCard("Cues") {
        ChoiceRow("Card stays", "${s.cueSeconds} s", ConversateSettings.CUE_SECONDS, { "$it s" }, model::setCueSeconds)
        ChoiceRow("At most", "${perMinute(s.maxCuesPerMinute)} / min", ConversateSettings.CUES_PER_MINUTE, { "${perMinute(it)} / min" }, model::setMaxCuesPerMinute)
        ChoiceRow("Cue after", "${s.minWords} words", ConversateSettings.MIN_WORDS, { "$it words" }, model::setMinWords)
        SupportingText("Fewer words and more cues per minute interrupt more.")
        SwitchRow("Cue cards", s.insights, model::setInsights, supporting = "Off: captions only")
        SwitchRow("Action items to QuickList", s.actionItemsToQuickList, model::setActionItemsToQuickList, supporting = "Found by your LLM after the session")
    }
}

@Composable
private fun EvalCard(ui: ConversateUi, model: ConversateModel) {
    val e = ui.eval
    SectionCard("Evaluate") {
        SupportingText("Replays labelled transcript windows through a decision backend and scores its cues.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DecisionBackendId.entries.forEach { id ->
                OutlinedButton(onClick = { model.runEval(id) }, enabled = e.running == null) { Text(id.label) }
            }
        }
        e.running?.let { id ->
            SupportingText("${id.label}: ${e.done} of ${if (e.total == 0) "?" else e.total} windows")
            TextButton(onClick = model::cancelEval) { Text("Cancel") }
        }
        OutcomeLine(e.result)
        e.reports.values.forEach { ReportLine(it) }
    }
}

@Composable
private fun ReportLine(r: EvalReport) {
    val p = r.precision?.let { "precision ${percent(it)}" } ?: "no cues proposed"
    val rc = r.recall?.let { "recall ${percent(it)}" } ?: "no cue expected"
    val latency = r.medianLatencyMs?.let { " · median $it ms" }.orEmpty()
    Text("${r.backend.label}: $p, $rc (${r.windows} windows)$latency", style = MaterialTheme.typography.bodyMedium)
}

private fun percent(x: Double): String = "${(x * 100).toInt()} %"

private fun perMinute(x: Double): String = if (x == x.toInt().toDouble()) x.toInt().toString() else x.toString()
