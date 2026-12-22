package net.prototux.dotlens.ui.apps

import kotlinx.coroutines.CoroutineScope
import net.prototux.dotlens.ui.apps.conversate.ConversateHistoryModel
import net.prototux.dotlens.ui.apps.conversate.ConversateModel
import net.prototux.dotlens.ui.apps.conversate.PrepNotesModel
import net.prototux.dotlens.ui.apps.navigate.NavigateModel
import net.prototux.dotlens.ui.apps.notes.NotesModel
import net.prototux.dotlens.ui.apps.quicklist.QuickListModel
import net.prototux.dotlens.ui.apps.teleprompt.TelepromptModel
import net.prototux.dotlens.ui.apps.terminal.TerminalModel
import net.prototux.dotlens.ui.apps.transcribe.TranscribeModel
import net.prototux.dotlens.ui.apps.translate.TranslateModel
import net.prototux.dotlens.ui.graph.AppGraph
import net.prototux.dotlens.ui.apps.brief.BriefModel

class ConversateModels(graph: AppGraph, scope: CoroutineScope) {
    val settings = ConversateModel(graph, scope)
    val prep = PrepNotesModel(graph, scope)
    val history = ConversateHistoryModel(graph, scope)
}

/** The P5 apps' state holders, alive with the app UI like the other screens' models; each app has its own screen. */
class AppsModels(graph: AppGraph, scope: CoroutineScope) {
    val hub = AppsHubModel(graph, scope)
    val conversate = ConversateModels(graph, scope)
    val brief = BriefModel(graph, scope)
    val translate = TranslateModel(graph, scope)
    val transcribe = TranscribeModel(graph, scope)
    val teleprompt = TelepromptModel(graph, scope)
    val navigate = NavigateModel(graph, scope)
    val quickList = QuickListModel(graph, scope)
    val notes = NotesModel(graph, scope)
    val terminal = TerminalModel(graph, scope)
}
