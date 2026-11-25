package net.prototux.nothingeven.ui.graph

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import net.prototux.nothingeven.ui.model.DecisionBackendId
import kotlin.time.Instant

/** Conversate's data: prep notes, the local knowledge base, past sessions, and the decision-model eval. */
interface ConversateBackend {
    /** Whether each decision backend can run with the current settings (Rules: always). */
    val readiness: StateFlow<Map<DecisionBackendId, Readiness>>

    /** Offered on the glasses' prep-note picker; newest first. */
    val prepNotes: StateFlow<List<PrepNote>>

    /** A note without [PrepNote.id] is added; [Outcome.Ok.detail] is never the text. */
    suspend fun savePrepNote(note: PrepNote): Outcome
    suspend fun deletePrepNote(id: String): Outcome

    /** The user's files in the knowledge base (PLAN §4b: prep notes and past sessions are in it too). */
    val knowledge: StateFlow<List<KnowledgeFile>>

    /** Opens the platform's file picker and indexes what the user picks. */
    suspend fun addKnowledgeFiles(): Outcome
    suspend fun removeKnowledgeFile(id: String): Outcome

    /** Newest first, at most [limit]; a blank [query] lists all, else sessions whose transcript or cues contain it. */
    fun sessions(query: String, limit: Int): Flow<List<ConversateSessionSummary>>

    /** Null when the session is gone. */
    suspend fun session(id: Long): ConversateSession?
    suspend fun deleteSession(id: Long): Outcome

    /** Adds the session's action items to QuickList; [Outcome.Ok.detail] says how many. */
    suspend fun actionItemsToQuickList(id: Long): Outcome

    /**
     * Cold: replays the labelled transcript windows (PLAN §5 P5 eval harness) through [backend], emitting
     * progress, and ends with one [EvalEvent.Done]. Cancelling the collection stops it.
     */
    fun evaluate(backend: DecisionBackendId): Flow<EvalEvent>
}

data class PrepNote(val id: String?, val title: String, val text: String, val updatedAt: Instant? = null)

/** [problem] says why the file could not be indexed (unreadable, unsupported type). */
data class KnowledgeFile(val id: String, val name: String, val bytes: Long, val indexed: Boolean, val problem: String? = null)

data class ConversateSessionSummary(val id: Long, val startedAt: Instant, val title: String, val seconds: Int, val cues: Int)

/** One cue card shown on the glasses. [dwellSeconds] is how long the wearer looked (`TAG_TRACKING_DATA`), if reported. */
data class CueEntry(val at: Instant, val kind: String, val title: String, val text: String, val dwellSeconds: Int? = null)

/** Post-session insights by the user's LLM; [talkRatio] (speaker to share, 0-1) only with a diarisation provider. */
data class Insights(
    val topics: List<String> = emptyList(),
    val questions: List<String> = emptyList(),
    val actionItems: List<String> = emptyList(),
    val talkRatio: Map<String, Double>? = null,
)

data class ConversateSession(
    val summary: ConversateSessionSummary,
    val transcript: List<CaptionLine>,
    val cues: List<CueEntry>,
    val summaryText: String?,
    val insights: Insights?,
)

sealed interface EvalEvent {
    data class Progress(val done: Int, val total: Int) : EvalEvent

    /** Last event; [report] is null when the run failed before scoring. */
    data class Done(val outcome: Outcome, val report: EvalReport?) : EvalEvent
}

/** A decision backend scored on labelled windows: a window labelled "cue" should get one, the others not. */
data class EvalReport(
    val backend: DecisionBackendId,
    val windows: Int,
    /** Windows labelled as deserving a cue. */
    val expected: Int,
    /** Windows the backend would have cued. */
    val proposed: Int,
    /** Windows both labelled and cued. */
    val correct: Int,
    val medianLatencyMs: Long? = null,
) {
    /** Null when nothing was proposed (or expected): a ratio of zero windows means nothing. */
    val precision: Double? get() = if (proposed == 0) null else correct.toDouble() / proposed
    val recall: Double? get() = if (expected == 0) null else correct.toDouble() / expected
}
