package net.prototux.dotlens.core.data.db

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import kotlin.coroutines.CoroutineContext
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/** [id] is the suggestionId the glasses confirm with (2.4.1 `EvenAISuggestionConfirmInfo`). */
data class Suggestion(val id: Long, val text: String, val pinned: Boolean, val useCount: Long, val lastUsed: Instant?)

/**
 * The Even AI home page's suggestions (D7 `suggestion`), learned from what the user asks: pinned first, then the
 * most asked, then the most recent.
 */
class SuggestionRepository internal constructor(private val db: DotLensDatabase, private val io: CoroutineContext) {
    fun top(limit: Long): Flow<List<Suggestion>> = db.suggestionQueries.top(limit, ::suggestion).asFlow().mapToList(io)

    suspend fun byId(id: Long): Suggestion? = withContext(io) { db.suggestionQueries.byId(id, ::suggestion).executeAsOneOrNull() }

    /** Counts one more ask of [text] (trimmed; blank is ignored), adding it on first use. */
    suspend fun learn(text: String, at: Instant) {
        val t = text.trim().takeIf { it.isNotEmpty() } ?: return
        withContext(io) {
            db.suggestionQueries.transaction {
                db.suggestionQueries.insertIfNew(t, at.toEpochMilliseconds())
                db.suggestionQueries.markUsedByText(at.toEpochMilliseconds(), t)
            }
        }
    }

    /** The user picked suggestion [id] on the glasses. */
    suspend fun used(id: Long, at: Instant) {
        withContext(io) { db.suggestionQueries.markUsed(at.toEpochMilliseconds(), id) }
    }

    suspend fun setPinned(id: Long, pinned: Boolean) {
        withContext(io) { db.suggestionQueries.setPinned(if (pinned) 1L else 0L, id) }
    }

    suspend fun delete(id: Long) {
        withContext(io) { db.suggestionQueries.delete(id) }
    }

    private fun suggestion(id: Long, text: String, pinned: Long, uses: Long, lastUsed: Long?, @Suppress("UNUSED_PARAMETER") created: Long) =
        Suggestion(id, text, pinned != 0L, uses, lastUsed?.let(::instant))
}
