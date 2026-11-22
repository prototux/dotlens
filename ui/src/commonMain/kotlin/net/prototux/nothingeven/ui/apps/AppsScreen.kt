package net.prototux.nothingeven.ui.apps

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.apps.conversate.ConversateSection
import net.prototux.nothingeven.ui.apps.navigate.NavigateSection
import net.prototux.nothingeven.ui.apps.notes.NotesSection
import net.prototux.nothingeven.ui.apps.quicklist.QuickListSection
import net.prototux.nothingeven.ui.apps.search.SearchSection
import net.prototux.nothingeven.ui.apps.stocks.StocksSection
import net.prototux.nothingeven.ui.apps.teleprompt.TelepromptSection
import net.prototux.nothingeven.ui.apps.terminal.TerminalSection
import net.prototux.nothingeven.ui.apps.transcribe.TranscribeSection
import net.prototux.nothingeven.ui.apps.translate.TranslateSection
import net.prototux.nothingeven.ui.common.ScreenColumn

/** The glasses' other native apps and the services behind them, one section at a time. */
@Composable
fun AppsScreen(models: AppsModels) {
    val section by models.section.collectAsState()
    ScreenColumn("Apps") {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppSection.entries.forEach { s ->
                FilterChip(selected = s == section, onClick = { models.show(s) }, label = { Text(s.title) })
            }
        }
        when (section) {
            AppSection.Conversate -> ConversateSection(models.conversate)
            AppSection.Translate -> TranslateSection(models.translate)
            AppSection.Transcribe -> TranscribeSection(models.transcribe)
            AppSection.Teleprompt -> TelepromptSection(models.teleprompt)
            AppSection.Navigate -> NavigateSection(models.navigate)
            AppSection.QuickList -> QuickListSection(models.quickList)
            AppSection.Notes -> NotesSection(models.notes)
            AppSection.Terminal -> TerminalSection(models.terminal)
            AppSection.Search -> SearchSection(models.search)
            AppSection.Stocks -> StocksSection(models.stocksWidget, models.stocks)
        }
    }
}
