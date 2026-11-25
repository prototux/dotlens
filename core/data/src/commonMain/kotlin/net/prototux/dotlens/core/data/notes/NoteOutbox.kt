package net.prototux.dotlens.core.data.notes

import kotlinx.coroutines.withContext
import net.prototux.dotlens.core.data.db.DotLensDatabase
import kotlin.coroutines.CoroutineContext
import kotlin.time.Instant

/** The back-end's own note that clashes with an unsynced one: same title, other text. */
data class TheirCopy(val id: String, val title: String, val body: String)

/**
 * A note kept on this device because the user's notes back-end refused it (D40). [meantFor] names that back-end
 * (for the UI), [reason] its last refusal; [conflict] is set when the back-end holds another note of that title.
 */
data class OutboxEntry(
    val note: StoredNote,
    val meantFor: String,
    val reason: String,
    val attempts: Int,
    val queuedAt: Instant,
    val lastAttempt: Instant?,
    val conflict: TheirCopy? = null,
)

/** Where unsynced notes wait (D40); [NoteOutbox] in the database, a fake in tests. */
interface NoteOutboxStore {
    /** Every waiting note, oldest first. */
    suspend fun all(): List<OutboxEntry>

    /** Stores a new note on this device and lists it as not synced, in one transaction. */
    suspend fun keep(title: String, body: String, pinned: Boolean, meantFor: String, reason: String, at: Instant): OutboxEntry

    /** Another attempt for [noteId] failed with [reason]. */
    suspend fun failed(noteId: Long, reason: String, at: Instant)

    /** The back-end holds [theirs], which clashes with [noteId]: the user decides. */
    suspend fun conflict(noteId: Long, theirs: TheirCopy, reason: String, at: Instant)

    /** [noteId] reached the back-end (or the user dropped it): the local copy and the entry go. */
    suspend fun sent(noteId: Long)

    /** The user keeps [noteId] on this device only: the note stays, the entry goes. */
    suspend fun release(noteId: Long)
}

/** [NoteOutboxStore] in the `note` and `note_outbox` tables. */
class NoteOutbox internal constructor(private val db: DotLensDatabase, private val io: CoroutineContext) : NoteOutboxStore {
    private val q get() = db.noteOutboxQueries
    private val notes get() = db.noteQueries

    override suspend fun all(): List<OutboxEntry> = withContext(io) {
        q.transactionWithResult {
            q.removeOrphans()
            q.all(::entry).executeAsList()
        }
    }

    override suspend fun keep(title: String, body: String, pinned: Boolean, meantFor: String, reason: String, at: Instant): OutboxEntry =
        withContext(io) {
            q.transactionWithResult {
                val ms = at.toEpochMilliseconds()
                notes.insert(title, body, if (pinned) 1L else 0L, ms, ms)
                val id = notes.lastInsertedId().executeAsOne()
                q.insert(id, meantFor, reason, ms)
                q.all(::entry).executeAsList().first { it.note.id == id }
            }
        }

    override suspend fun failed(noteId: Long, reason: String, at: Instant) {
        withContext(io) { q.failed(reason, at.toEpochMilliseconds(), noteId) }
    }

    override suspend fun conflict(noteId: Long, theirs: TheirCopy, reason: String, at: Instant) {
        withContext(io) { q.conflict(reason, at.toEpochMilliseconds(), theirs.id, theirs.title, theirs.body, noteId) }
    }

    override suspend fun sent(noteId: Long) {
        withContext(io) {
            q.transaction {
                q.remove(noteId)
                q.deleteNote(noteId)
            }
        }
    }

    override suspend fun release(noteId: Long) {
        withContext(io) { q.remove(noteId) }
    }

    /** One row of the join. */
    private fun entry(
        id: Long, title: String, body: String, pinned: Long, created: Long, modified: Long, revision: Long,
        meantFor: String, reason: String, attempts: Long, queued: Long, lastAttempt: Long?,
        theirId: String?, theirTitle: String?, theirBody: String?,
    ) = OutboxEntry(
        note = StoredNote(id, title, body, pinned != 0L, Instant.fromEpochMilliseconds(created), Instant.fromEpochMilliseconds(modified), revision),
        meantFor = meantFor,
        reason = reason,
        attempts = attempts.toInt(),
        queuedAt = Instant.fromEpochMilliseconds(queued),
        lastAttempt = lastAttempt?.let(Instant::fromEpochMilliseconds),
        conflict = theirId?.let { TheirCopy(it, theirTitle.orEmpty(), theirBody.orEmpty()) },
    )
}

/** App-side pins for notes whose own format has no place for one (see NotePin.sq), per back-end [scope]. */
class NotePinRepository internal constructor(private val db: DotLensDatabase, private val io: CoroutineContext) {
    private val q get() = db.notePinQueries

    suspend fun pinned(scope: String): Set<String> = withContext(io) { q.pinned(scope).executeAsList().toSet() }

    suspend fun set(scope: String, key: String, pinned: Boolean) {
        withContext(io) { if (pinned) q.pin(scope, key) else q.unpin(scope, key) }
    }
}
