package net.prototux.nothingeven.ui.apps

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.prototux.nothingeven.ui.apps.conversate.ConversateHistoryModel
import net.prototux.nothingeven.ui.apps.conversate.ConversateModel
import net.prototux.nothingeven.ui.apps.conversate.PrepNotesModel
import net.prototux.nothingeven.ui.apps.navigate.NavigateModel
import net.prototux.nothingeven.ui.apps.notes.NotesModel
import net.prototux.nothingeven.ui.apps.quicklist.QuickListModel
import net.prototux.nothingeven.ui.apps.search.SEARCH_KIND
import net.prototux.nothingeven.ui.apps.stocks.STOCKS_KIND
import net.prototux.nothingeven.ui.apps.teleprompt.TelepromptModel
import net.prototux.nothingeven.ui.apps.terminal.TerminalModel
import net.prototux.nothingeven.ui.apps.transcribe.TranscribeModel
import net.prototux.nothingeven.ui.apps.translate.TranslateModel
import net.prototux.nothingeven.ui.dashboard.DashboardModel
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.providers.ProvidersModel

/** The sections of the Apps screen, in the order offered. */
enum class AppSection(val title: String) {
    Conversate("Conversate"),
    Translate("Translate"),
    Transcribe("Transcribe"),
    Teleprompt("Teleprompt"),
    Navigate("Navigate"),
    QuickList("QuickList"),
    Notes("Notes"),
    Terminal("Terminal"),
    Search("Search"),
    Stocks("Stocks"),
}

class ConversateModels(graph: AppGraph, scope: CoroutineScope) {
    val settings = ConversateModel(graph, scope)
    val prep = PrepNotesModel(graph, scope)
    val history = ConversateHistoryModel(graph, scope)
}

/** The Apps screen's state holders, alive with the app UI like the other screens' models. */
class AppsModels(graph: AppGraph, scope: CoroutineScope) {
    private val current = MutableStateFlow(AppSection.Conversate)
    val section: StateFlow<AppSection> = current.asStateFlow()

    val conversate = ConversateModels(graph, scope)
    val translate = TranslateModel(graph, scope)
    val transcribe = TranscribeModel(graph, scope)
    val teleprompt = TelepromptModel(graph, scope)
    val navigate = NavigateModel(graph, scope)
    val quickList = QuickListModel(graph, scope)
    val notes = NotesModel(graph, scope)
    val terminal = TerminalModel(graph, scope)
    val search = ProvidersModel(graph, scope, listOf(SEARCH_KIND))
    val stocks = ProvidersModel(graph, scope, listOf(STOCKS_KIND))

    /** Its own instance: the Stocks section edits the dashboard's stocks widget without sharing notices. */
    val stocksWidget = DashboardModel(graph, scope)

    fun show(section: AppSection) {
        current.value = section
    }
}
