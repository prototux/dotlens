package net.prototux.nothingeven.core.data.db.conversate

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import net.prototux.nothingeven.core.data.db.NeDatabase
import net.prototux.nothingeven.core.data.db.instant
import kotlin.coroutines.CoroutineContext
import kotlin.time.Instant

/** A saved Conversate session (D7 `conversate_session`); the JSON columns are the feature's own format. */
data class ConversateSessionRecord(
    val id: Long,
    val startedAt: Instant,
    val endedAt: Instant?,
    val title: String,
    val noteDocId: Long?,
    val decisionModel: String,
    val transcript: String,
    val summary: String,
    val insightsJson: String?,
    val statsJson: String?,
)

/** A shown cue card (D7 `cue`). [tagId] is the id the glasses report its dwell time with. */
data class CueRecord(
    val sessionId: Long,
    val tagId: Int,
    val kind: String,
    val title: String,
    val text: String,
    val reason: String,
    val decidedBy: String,
    val citationsJson: String?,
    val askedAt: Instant,
    val shownAt: Instant,
    val dwellMs: Long? = null,
)

/** The Conversate sessions and their cue cards. Nothing here leaves the device. */
class ConversateRepository internal constructor(private val db: NeDatabase, private val io: CoroutineContext) {
    /** Returns the new session's id. */
    suspend fun start(at: Instant, title: String, noteDocId: Long?, decisionModel: String): Long = withContext(io) {
        db.conversateSessionQueries.transactionWithResult {
            db.conversateSessionQueries.insert(at.toEpochMilliseconds(), title, noteDocId, decisionModel)
            db.conversateSessionQueries.lastInsertedId().executeAsOne()
        }
    }

    suspend fun finish(
        id: Long,
        at: Instant,
        title: String,
        transcript: String,
        summary: String,
        insightsJson: String?,
        statsJson: String?,
    ) {
        withContext(io) {
            db.conversateSessionQueries.finish(at.toEpochMilliseconds(), title, transcript, summary, insightsJson, statsJson, id)
        }
    }

    suspend fun session(id: Long): ConversateSessionRecord? =
        withContext(io) { db.conversateSessionQueries.byId(id, ::session).executeAsOneOrNull() }

    fun recent(limit: Long): Flow<List<ConversateSessionRecord>> =
        db.conversateSessionQueries.recent(limit, ::session).asFlow().mapToList(io)

    /** Deletes the session and its cues (foreign key cascade). */
    suspend fun delete(id: Long) {
        withContext(io) { db.conversateSessionQueries.delete(id) }
    }

    /** Fails with an SQL exception when the session does not exist. */
    suspend fun addCue(c: CueRecord) {
        withContext(io) {
            db.cueQueries.insert(
                c.sessionId, c.tagId.toLong(), c.kind, c.title, c.text, c.reason, c.decidedBy, c.citationsJson,
                c.askedAt.toEpochMilliseconds(), c.shownAt.toEpochMilliseconds(),
            )
        }
    }

    suspend fun setDwell(sessionId: Long, tagId: Int, dwellMs: Long) {
        withContext(io) { db.cueQueries.setDwell(dwellMs, sessionId, tagId.toLong()) }
    }

    suspend fun cues(sessionId: Long): List<CueRecord> = withContext(io) {
        db.cueQueries.bySession(sessionId) { _, session, tag, kind, title, text, reason, decidedBy, citations, asked, shown, dwell ->
            CueRecord(session, tag.toInt(), kind, title, text, reason, decidedBy, citations, instant(asked), instant(shown), dwell)
        }.executeAsList()
    }

    @Suppress("LongParameterList")
    private fun session(
        id: Long,
        started: Long,
        ended: Long?,
        title: String,
        noteDocId: Long?,
        model: String,
        transcript: String,
        summary: String,
        insights: String?,
        stats: String?,
    ) = ConversateSessionRecord(id, instant(started), ended?.let(::instant), title, noteDocId, model, transcript, summary, insights, stats)
}
