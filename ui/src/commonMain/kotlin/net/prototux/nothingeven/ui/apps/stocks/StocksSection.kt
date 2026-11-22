package net.prototux.nothingeven.ui.apps.stocks

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import net.prototux.nothingeven.ui.common.ChoiceRow
import net.prototux.nothingeven.ui.common.NoticeBar
import net.prototux.nothingeven.ui.common.SavedTextField
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.dashboard.DashboardModel
import net.prototux.nothingeven.ui.model.WidgetKind
import net.prototux.nothingeven.ui.providers.ProviderCards
import net.prototux.nothingeven.ui.providers.ProvidersModel

/**
 * Stocks: the dashboard widget's provider (D33: the self-hosted proxy, or a JSON endpoint) and its symbols. The
 * same settings as the Dashboard screen; here with the provider's own fields (the proxy URL).
 */
@Composable
fun StocksSection(dashboard: DashboardModel, providers: ProvidersModel) {
    val d by dashboard.state.collectAsState()
    val p by providers.state.collectAsState()
    NoticeBar(d.actions, dashboard::dismissNotice)
    val widget = d.widgets.firstOrNull { it.kind == WidgetKind.Stocks }
    SectionCard("Stocks") {
        if (widget != null) {
            ChoiceRow("Quotes from", widget.provider?.label ?: "Pick one", widget.choices, { it.label }, { dashboard.setProvider(WidgetKind.Stocks, it.id) })
        }
        SavedTextField(
            "Symbols", d.stockSymbols.joinToString(", "), dashboard::setStockSymbols, placeholder = "AAPL, AIR.PA, ^GSPC",
            hint = if (d.hiddenSymbols.isEmpty()) "Commas or spaces between symbols" else "Not shown (the glasses have fewer slots): ${d.hiddenSymbols.joinToString()}",
        )
        SupportingText("The proxy (server/stocks-proxy) asks Stooq first, then Yahoo, and caches quotes.")
    }
    NoticeBar(p.actions, providers::dismissNotice)
    ProviderCards(p, providers)
}

/** The provider kind the Stocks section shows. */
const val STOCKS_KIND = "stocks"
