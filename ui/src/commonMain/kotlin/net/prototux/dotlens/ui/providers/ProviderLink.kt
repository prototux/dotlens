package net.prototux.nothingeven.ui.providers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.common.ChoiceButton
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.shell.LocalNavigator
import net.prototux.nothingeven.ui.shell.Route
import net.prototux.nothingeven.ui.theme.ThemedOutlinedButton

/** One line per provider kind an app uses: what is picked and whether it still needs setting up. */
enum class ProviderReadiness { Ready, NeedsSetup, Unavailable }

data class ProviderSummary(
    val kind: String,
    val label: String,
    val picked: String?,
    val readiness: ProviderReadiness,
    val detail: String?,
    /** Implementations the app screen may switch between (D44); empty when there is nothing to choose. */
    val choices: List<FactoryOption> = emptyList(),
)

/** Shown for a kind no implementation in this build provides. */
internal const val NOT_IN_THIS_VERSION = "Not available in this version yet."

/** What an app screen shows of [ui] (D41: the servers, models and keys themselves are edited on Providers only). */
fun summaries(ui: ProvidersUi): List<ProviderSummary> =
    ui.forms.map { f ->
        val choices = if (f.pickedOnDashboard || f.options.size < 2) emptyList() else f.options
        when {
            f.ref == null -> ProviderSummary(f.kind, f.label, null, ProviderReadiness.Unavailable, f.unavailable ?: "Nothing picked", choices)
            f.problems.isNotEmpty() -> ProviderSummary(f.kind, f.label, f.selected?.label, ProviderReadiness.NeedsSetup, f.problems.first(), choices)
            else -> ProviderSummary(f.kind, f.label, f.selected?.label, ProviderReadiness.Ready, null, choices)
        }
    } + ui.missing.map { ProviderSummary(it, ProviderLabels.kind(it), null, ProviderReadiness.Unavailable, NOT_IN_THIS_VERSION) }

/** The kind a "Set up in Providers" link opens on: the first that still needs setting up, else the first. */
internal fun linkTarget(summaries: List<ProviderSummary>): String? =
    (summaries.firstOrNull { it.readiness != ProviderReadiness.Ready } ?: summaries.firstOrNull())?.kind

/**
 * The provider card of an app screen: [why] says what the app uses it for; each kind shows its pick (a picker when
 * there is a choice) and its state, and one button opens the Providers screen, with
 * [linkTarget]'s row expanded, where they are set up.
 */
@Composable
fun ProviderLinkCard(model: ProvidersModel, why: String, title: String = "Uses") {
    val ui by model.state.collectAsState()
    SectionCard(title) {
        SupportingText(why)
        val summaries = summaries(ui)
        summaries.forEach { SummaryRow(it, model) }
        val navigator = LocalNavigator.current
        if (navigator != null) {
            ThemedOutlinedButton(onClick = {
                linkTarget(summaries)?.let(ProviderFocus::request)
                navigator.open(Route.Providers)
            }) { Text("Set up in Providers") }
        } else {
            SupportingText("Set these up on the Providers screen.")
        }
    }
}

@Composable
private fun SummaryRow(s: ProviderSummary, model: ProvidersModel) {
    Column {
        if (s.choices.isEmpty()) {
            Text("${s.label}: ${s.picked ?: "none"}", style = MaterialTheme.typography.bodyLarge)
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(s.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                ChoiceButton(s.picked ?: "Pick one", s.choices, { it.label + if (it.evenCloud) " (Even cloud)" else "" }, { model.select(s.kind, it.id) })
            }
        }
        val color = if (s.readiness == ProviderReadiness.Ready) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
        SupportingText(
            when (s.readiness) {
                ProviderReadiness.Ready -> "Set up"
                ProviderReadiness.NeedsSetup -> "Needs setting up: ${s.detail}"
                ProviderReadiness.Unavailable -> s.detail ?: "Not available"
            },
            color,
        )
    }
}
