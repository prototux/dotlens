package net.prototux.nothingeven.core.features.conversate

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.prototux.nothingeven.core.data.db.conversate.ConversateRepository
import net.prototux.nothingeven.core.data.db.conversate.CueRecord
import net.prototux.nothingeven.core.device.conversate.CueKind
import net.prototux.nothingeven.core.features.configName
import net.prototux.nothingeven.core.features.conversate.engine.EngineStats
import kotlin.time.Duration
import kotlin.time.Instant

/** A cue card as it went to the glasses. */
data class ShownCue(
    val tagId: Int,
    val kind: CueKind,
    val title: String,
    val text: String,
    val reason: String,
    val decidedBy: String,
    val citations: List<KbSnippet>,
    val askedAt: Instant,
    val shownAt: Instant,
)

/** A session at its end; [insightsJson] is [SessionInsights.toJson], [statsJson] the engine's counters. */
data class FinishedSession(
    val endedAt: Instant,
    val title: String,
    val transcript: String,
    val summary: String,
    val insightsJson: String?,
    val statsJson: String?,
)

/** Where sessions are kept: [DbSessionStore], or nothing when `save_sessions` is off. May throw (SQL errors). */
interface SessionStore {
    suspend fun start(at: Instant, title: String, noteDocId: Long?, decisionModel: String): Long

    suspend fun cue(sessionId: Long, cue: ShownCue)

    suspend fun dwell(sessionId: Long, tagId: Int, shown: Duration)

    /** May be called twice: once with the raw transcript, again with the summary and insights. */
    suspend fun finish(sessionId: Long, session: FinishedSession)
}

class DbSessionStore(private val repo: ConversateRepository) : SessionStore {
    override suspend fun start(at: Instant, title: String, noteDocId: Long?, decisionModel: String): Long =
        repo.start(at, title, noteDocId, decisionModel)

    override suspend fun cue(sessionId: Long, cue: ShownCue) {
        val citations = cue.citations.takeIf { it.isNotEmpty() }?.let { list ->
            JsonArray(list.map { buildJsonObject { put("doc", it.docId); put("citation", it.citation) } }).toString()
        }
        repo.addCue(
            CueRecord(
                sessionId, cue.tagId, cue.kind.configName(), cue.title, cue.text, cue.reason, cue.decidedBy, citations,
                cue.askedAt, cue.shownAt,
            ),
        )
    }

    override suspend fun dwell(sessionId: Long, tagId: Int, shown: Duration) {
        repo.setDwell(sessionId, tagId, shown.inWholeMilliseconds)
    }

    override suspend fun finish(sessionId: Long, session: FinishedSession) {
        repo.finish(sessionId, session.endedAt, session.title, session.transcript, session.summary, session.insightsJson, session.statsJson)
    }
}

/** The engine's counters as the `stats_json` column. */
internal fun statsJson(stats: EngineStats, fallbacks: Int): String = buildJsonObject {
    put("segments", stats.segments)
    put("words", stats.words)
    put("cues", stats.cues)
    put("stale_drops", stats.staleDrops)
    put("failures", stats.failures)
    put("model_fallbacks", fallbacks)
    put("last_skip", JsonPrimitive(stats.lastSkip))
}.toString()
