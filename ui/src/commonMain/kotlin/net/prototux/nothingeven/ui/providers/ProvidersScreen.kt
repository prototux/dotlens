package net.prototux.nothingeven.ui.providers

import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import net.prototux.nothingeven.ui.common.NoticeBar
import net.prototux.nothingeven.ui.common.ScreenColumn
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText

/**
 * Every provider kind as a collapsible row with a status dot, grouped (see [ProviderCatalog]). Opening the screen
 * tests the configured providers once ([ProvidersModel.opened]); a link from an app screen ([ProviderFocus]) opens
 * with that provider expanded and scrolled into view.
 */
@Composable
fun ProvidersScreen(model: ProvidersModel) {
    val ui by model.state.collectAsState()
    var scrollTo by remember { mutableStateOf<String?>(null) }
    DisposableEffect(model) {
        model.opened()
        onDispose { model.closed() }
    }
    LaunchedEffect(model) {
        // Also while the screen is already shown (a two-pane window): each new request is taken once.
        ProviderFocus.requests.collect {
            val kind = ProviderFocus.take() ?: return@collect
            model.focus(kind)
            scrollTo = kind
        }
    }
    ScreenColumn("Providers") {
        NoticeBar(ui.actions, model::dismissNotice)
        SupportingText(
            "The services behind Even AI, the dashboard and the other features. Tap one to set it up; the dot shows " +
                "whether its last connection test passed. Fields marked * are required; API keys are kept in the " +
                "system's secret store.",
        )
        ProviderList(ui, model, scrollTo) { scrollTo = null }
    }
}

/** [ui]'s kinds, one card per group, one row per kind. */
@Composable
fun ProviderList(ui: ProvidersUi, model: ProvidersModel, scrollTo: String? = null, onScrolled: () -> Unit = {}) {
    providerGroups(ui).forEach { group ->
        SectionCard(group.title) {
            group.rows.forEachIndexed { i, row ->
                if (i > 0) HorizontalDivider()
                val saving = row.form?.ref?.let { ui.actions.isRunning(ProvidersModel.saveName(it)) } ?: false
                ProviderRow(row, saving, model, scrollTo == row.kind, onScrolled)
            }
        }
    }
}
