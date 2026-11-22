package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import net.prototux.nothingeven.core.data.db.conversate.ConversateRepository
import net.prototux.nothingeven.core.data.db.conversate.ConversateSessionRecord
import net.prototux.nothingeven.core.data.db.conversate.KbKind
import net.prototux.nothingeven.core.data.db.conversate.KnowledgeBase
import net.prototux.nothingeven.core.features.conversate.DbKnowledge
import net.prototux.nothingeven.core.features.conversate.SessionInsights
import net.prototux.nothingeven.ui.graph.CaptionLine
import net.prototux.nothingeven.ui.graph.ConversateBackend
import net.prototux.nothingeven.ui.graph.ConversateSession
import net.prototux.nothingeven.ui.graph.ConversateSessionSummary
import net.prototux.nothingeven.ui.graph.CueEntry
import net.prototux.nothingeven.ui.graph.EvalEvent
import net.prototux.nothingeven.ui.graph.Insights
import net.prototux.nothingeven.ui.graph.KnowledgeFile
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.PrepNote
import net.prototux.nothingeven.ui.graph.Readiness
import net.prototux.nothingeven.ui.model.DecisionBackendId
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Conversate's data on this device: prep notes and the user's files in the knowledge base ([kb]), past sessions
 * and their cues ([history]), action items sent to QuickList through [addTask]. [problem] says why a decision
 * model cannot run (null: it can); it is asked again whenever [settingsChanged] emits (config or secrets).
 * Adding files and the eval need a file picker and labelled windows the apps do not have yet: they say so.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveConversate(
    private val kb: KnowledgeBase,
    private val history: ConversateRepository,
    private val addTask: suspend (String) -> Outcome,
    private val problem: suspend (DecisionBackendId) -> String?,
    settingsChanged: Flow<Any?>,
    scope: CoroutineScope,
    private val clock: () -> Instant = { Clock.System.now() },
) : ConversateBackend {
    private val notes = MutableStateFlow<List<PrepNote>>(emptyList())
    private val files = MutableStateFlow<List<KnowledgeFile>>(emptyList())

    override val prepNotes: StateFlow<List<PrepNote>> = notes.asStateFlow()
    override val knowledge: StateFlow<List<KnowledgeFile>> = files.asStateFlow()

    override val readiness: StateFlow<Map<DecisionBackendId, Readiness>> = settingsChanged
        .mapLatest { DecisionBackendId.entries.associateWith { readinessOf(it) } }
        .stateIn(scope, SharingStarted.Eagerly, mapOf(DecisionBackendId.Rules to Readiness(true, RULES)))

    init {
        scope.launch { reload() }
    }

    override suspend fun savePrepNote(note: PrepNote): Outcome {
        val id = note.id
        if (id == null) kb.add(KbKind.PrepNote, note.title, note.text, clock())
        else kb.update(id.toLongOrNull() ?: return unknown(id), note.title, note.text, clock())
        reload()
        return Outcome.Ok()
    }

    override suspend fun deletePrepNote(id: String): Outcome = deleteDoc(id)

    override suspend fun addKnowledgeFiles(): Outcome = Outcome.Unsupported("no file picker in this build yet")

    override suspend fun removeKnowledgeFile(id: String): Outcome = deleteDoc(id)

    override fun sessions(query: String, limit: Int): Flow<List<ConversateSessionSummary>> {
        val q = query.trim()
        // A search reads further back than the list shows, then keeps the newest matches.
        return history.recent(if (q.isEmpty()) limit.toLong() else SEARCH_SCAN).map { all ->
            all.asSequence().filter { q.isEmpty() || it.matches(q) }.take(limit).map { it.toSummary() }.toList()
        }
    }

    override suspend fun session(id: Long): ConversateSession? {
        val s = history.session(id) ?: return null
        val cues = history.cues(id).map { CueEntry(it.shownAt, it.kind, it.title, it.text, it.dwellMs?.let { ms -> (ms / 1000).toInt() }) }
        val insights = s.insightsJson?.let(SessionInsights::fromJson)?.let { i ->
            Insights(i.topics, i.questions, i.actionItems.map { it.text }, i.talk?.shares)
        }
        return ConversateSession(s.toSummary(), transcript(s), cues, s.summary.ifBlank { null }, insights)
    }

    /** The session's copy in the knowledge base goes too, so a deleted session is never cited again. */
    override suspend fun deleteSession(id: Long): Outcome {
        history.delete(id)
        kb.docs(KbKind.Session).filter { it.source == "${DbKnowledge.SESSION_SOURCE}$id" }.forEach { kb.delete(it.id) }
        return Outcome.Ok()
    }

    override suspend fun actionItemsToQuickList(id: Long): Outcome {
        val s = history.session(id) ?: return Outcome.Failed("No session $id")
        val items = s.insightsJson?.let(SessionInsights::fromJson)?.actionItems.orEmpty()
        if (items.isEmpty()) return Outcome.Ok("This session has no action items")
        for ((i, item) in items.withIndex()) {
            val r = addTask(item.text)
            if (r !is Outcome.Ok) return Outcome.Failed("$i of ${items.size} added to QuickList; then: ${(r as? Outcome.Failed)?.detail ?: r}")
        }
        return Outcome.Ok(if (items.size == 1) "1 item added to QuickList" else "${items.size} items added to QuickList")
    }

    override fun evaluate(backend: DecisionBackendId): Flow<EvalEvent> =
        flowOf(EvalEvent.Done(Outcome.Unsupported("not in the apps yet; run `ne conversate-eval` with the labelled windows"), null))

    private suspend fun readinessOf(id: DecisionBackendId): Readiness =
        if (id == DecisionBackendId.Rules) Readiness(true, RULES)
        else problem(id)?.let { Readiness(false, it) } ?: Readiness(true, "set up in Providers")

    private suspend fun reload() {
        notes.value = kb.docs(KbKind.PrepNote).map { PrepNote(it.id.toString(), it.title, it.body, it.updatedAt) }
        files.value = kb.docs(KbKind.File).map { KnowledgeFile(it.id.toString(), it.title, it.body.encodeToByteArray().size.toLong(), indexed = true) }
    }

    private suspend fun deleteDoc(id: String): Outcome {
        kb.delete(id.toLongOrNull() ?: return unknown(id))
        reload()
        return Outcome.Ok()
    }

    private fun unknown(id: String) = Outcome.Failed("No document $id")

    private fun ConversateSessionRecord.matches(q: String): Boolean =
        title.contains(q, ignoreCase = true) || transcript.contains(q, ignoreCase = true) || summary.contains(q, ignoreCase = true)

    private fun ConversateSessionRecord.toSummary() = ConversateSessionSummary(
        id = id,
        startedAt = startedAt,
        title = title,
        seconds = endedAt?.let { (it - startedAt).inWholeSeconds.toInt() } ?: 0,
        cues = cueCount(statsJson),
    )

    private companion object {
        // The help text already says "always available".
        const val RULES = "ready"
        const val SEARCH_SCAN = 500L

        /** `[mm:ss] text`, as the session writes each transcript line (a speaker, when known, is part of the text). */
        val LINE = Regex("""^\[(\d+):(\d{2})] (.*)$""")

        fun transcript(s: ConversateSessionRecord): List<CaptionLine> = s.transcript.lines().filter { it.isNotBlank() }.map { line ->
            val m = LINE.matchEntire(line)
            if (m == null) CaptionLine(s.startedAt, line)
            else CaptionLine(s.startedAt + (m.groupValues[1].toLong() * 60 + m.groupValues[2].toLong()).seconds, m.groupValues[3])
        }

        /** `stats_json`'s `cues` counter; 0 when it is missing. */
        fun cueCount(stats: String?): Int = try {
            ((stats?.let(Json::parseToJsonElement) as? JsonObject)?.get("cues") as? JsonPrimitive)?.intOrNull ?: 0
        } catch (e: SerializationException) {
            0
        }
    }
}
