package net.prototux.nothingeven.ui.providers

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.shell.LocalNavigator
import net.prototux.nothingeven.ui.shell.Route
import net.prototux.nothingeven.ui.theme.ThemedOutlinedButton

/** One line per provider kind an app uses: what is picked and whether it still needs setting up. */
enum class ProviderReadiness { Ready, NeedsSetup, Unavailable }

data class ProviderSummary(val kind: String, val label: String, val picked: String?, val readiness: ProviderReadiness, val detail: String?)

/** What an app screen shows of [ui] (D41: the servers, models and keys themselves are edited on Providers only). */
fun summaries(ui: ProvidersUi): List<ProviderSummary> =
    ui.forms.map { f ->
        when {
            f.ref == null -> ProviderSummary(f.kind, f.label, null, ProviderReadiness.Unavailable, f.unavailable ?: "Nothing picked")
            f.problems.isNotEmpty() -> ProviderSummary(f.kind, f.label, f.selected?.label, ProviderReadiness.NeedsSetup, f.problems.first())
            else -> ProviderSummary(f.kind, f.label, f.selected?.label, ProviderReadiness.Ready, null)
        }
    } + ui.missing.map { ProviderSummary(it, ProviderLabels.kind(it), null, ProviderReadiness.Unavailable, "No provider for this is built yet") }

/**
 * The provider card of an app screen: [why] says what the app uses it for, each kind its pick and state, and one
 * button opens the Providers screen where they are set up.
 */
@Composable
fun ProviderLinkCard(model: ProvidersModel, why: String) {
    val ui by model.state.collectAsState()
    SectionCard("Uses") {
        SupportingText(why)
        summaries(ui).forEach { SummaryRow(it) }
        val navigator = LocalNavigator.current
        if (navigator != null) {
            ThemedOutlinedButton(onClick = { navigator.open(Route.Providers) }) { Text("Set up in Providers") }
        } else {
            SupportingText("Set these up on the Providers screen.")
        }
    }
}

@Composable
private fun SummaryRow(s: ProviderSummary) {
    Column {
        Text("${s.label}: ${s.picked ?: "none"}", style = MaterialTheme.typography.bodyLarge)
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
