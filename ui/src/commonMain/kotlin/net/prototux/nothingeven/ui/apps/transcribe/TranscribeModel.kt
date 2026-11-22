package net.prototux.nothingeven.ui.apps.transcribe

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import net.prototux.nothingeven.ui.apps.editApps
import net.prototux.nothingeven.ui.apps.refused
import net.prototux.nothingeven.ui.common.ActionStatus
import net.prototux.nothingeven.ui.common.ActionTracker
import net.prototux.nothingeven.ui.common.BrowserUi
import net.prototux.nothingeven.ui.common.HistoryBrowser
import net.prototux.nothingeven.ui.common.SettingsEditor
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.Transcript
import net.prototux.nothingeven.ui.graph.TranscriptSummary
import net.prototux.nothingeven.ui.model.Feature
import net.prototux.nothingeven.ui.model.Languages
import net.prototux.nothingeven.ui.model.TranscribeSettings
import net.prototux.nothingeven.ui.providers.ProvidersModel

data class TranscribeUi(
    val settings: TranscribeSettings = TranscribeSettings(),
    val enabled: Boolean = true,
    val history: BrowserUi<TranscriptSummary, Transcript> = BrowserUi(),
    val actions: ActionStatus = ActionStatus(),
    /** False: no transcript store yet, only "Save each transcript to Notes". */
    val keepsHistory: Boolean = true,
)

/** Transcribe: the spoken language, saving to Notes, and past transcripts (search, read, export, delete). */
class TranscribeModel(graph: AppGraph, scope: CoroutineScope) {
    private val actions = ActionTracker(scope)
    private val editor = SettingsEditor(graph.settings, actions, scope)
    private val backend = graph.apps.transcribe
    private val browser = HistoryBrowser(
        scope, actions, OPEN,
        list = { q -> backend.transcripts(q, HistoryBrowser.LIMIT) },
        load = { s: TranscriptSummary -> backend.transcript(s.id) },
        id = { t: Transcript -> t.summary.id },
    )

    /** Speech to text is the provider that does the work. */
    val providers = ProvidersModel(graph, scope, listOf(PROVIDER_KIND))

    val state: StateFlow<TranscribeUi> = combine(graph.settings.settings, browser.state, actions.status) { s, h, a ->
        TranscribeUi(s.apps.transcribe, s.feature(Feature.Transcribe).enabled, h, a, backend.keepsHistory)
    }.stateIn(scope, SharingStarted.Eagerly, TranscribeUi(graph.settings.settings.value.apps.transcribe, keepsHistory = backend.keepsHistory))

    fun setLanguage(code: String) {
        val known = code == Languages.AUTO || Languages.ALL.any { it.code == code }
        if (actions.refused(SAVE, if (known) null else "Unknown language $code")) return
        edit { it.copy(language = code) }
    }

    fun setSaveToNotes(on: Boolean) = edit { it.copy(saveToNotes = on) }

    fun search(text: String) = browser.search(text)
    fun open(item: TranscriptSummary) = browser.open(item)
    fun close() = browser.close()

    fun delete(id: Long) = actions.run(DELETE) { backend.delete(id).also { if (it is Outcome.Ok) browser.closeIf(id) } }

    fun exportToNotes(id: Long) = actions.run(EXPORT) { backend.exportToNotes(id) }

    fun dismissNotice() = actions.dismiss()

    private fun edit(change: (TranscribeSettings) -> TranscribeSettings) = editor.editApps(SAVE) { it.copy(transcribe = change(it.transcribe)) }

    companion object {
        const val SAVE = "Save Transcribe settings"
        const val OPEN = "Open transcript"
        const val DELETE = "Delete transcript"
        const val EXPORT = "Save to Notes"
        const val PROVIDER_KIND = "stt"
    }
}
