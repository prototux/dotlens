package net.prototux.nothingeven.ui.apps

import kotlinx.coroutines.CoroutineScope
import net.prototux.nothingeven.ui.apps.conversate.ConversateHistoryModel
import net.prototux.nothingeven.ui.apps.conversate.ConversateModel
import net.prototux.nothingeven.ui.apps.conversate.PrepNotesModel
import net.prototux.nothingeven.ui.apps.navigate.NavigateModel
import net.prototux.nothingeven.ui.apps.notes.NotesModel
import net.prototux.nothingeven.ui.apps.quicklist.QuickListModel
import net.prototux.nothingeven.ui.apps.teleprompt.TelepromptModel
import net.prototux.nothingeven.ui.apps.terminal.TerminalModel
import net.prototux.nothingeven.ui.apps.transcribe.TranscribeModel
import net.prototux.nothingeven.ui.apps.translate.TranslateModel
import net.prototux.nothingeven.ui.graph.AppGraph

class ConversateModels(graph: AppGraph, scope: CoroutineScope) {
    val settings = ConversateModel(graph, scope)
    val prep = PrepNotesModel(graph, scope)
    val history = ConversateHistoryModel(graph, scope)
}

/** The P5 apps' state holders, alive with the app UI like the other screens' models; each app has its own screen. */
class AppsModels(graph: AppGraph, scope: CoroutineScope) {
    val hub = AppsHubModel(graph, scope)
    val conversate = ConversateModels(graph, scope)
    val translate = TranslateModel(graph, scope)
    val transcribe = TranscribeModel(graph, scope)
    val teleprompt = TelepromptModel(graph, scope)
    val navigate = NavigateModel(graph, scope)
    val quickList = QuickListModel(graph, scope)
    val notes = NotesModel(graph, scope)
    val terminal = TerminalModel(graph, scope)
}
