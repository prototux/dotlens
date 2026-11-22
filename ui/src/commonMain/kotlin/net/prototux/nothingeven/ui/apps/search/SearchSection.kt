package net.prototux.nothingeven.ui.apps.search

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import net.prototux.nothingeven.ui.common.NoticeBar
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.providers.ProviderCards
import net.prototux.nothingeven.ui.providers.ProvidersModel

/** Web search (D31: SearXNG or OpenSERP), the provider form of the `search` kind. */
@Composable
fun SearchSection(providers: ProvidersModel) {
    val ui by providers.state.collectAsState()
    SectionCard("Web search") {
        SupportingText("Even AI and Conversate cues may search the web through your own SearXNG or OpenSERP instance.")
    }
    NoticeBar(ui.actions, providers::dismissNotice)
    ProviderCards(ui, providers)
}

/** The provider kind the Search section shows. */
const val SEARCH_KIND = "search"
