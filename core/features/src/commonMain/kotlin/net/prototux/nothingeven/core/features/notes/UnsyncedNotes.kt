package net.prototux.nothingeven.core.features.notes

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.nothingeven.core.data.notes.NoteOutboxStore
import net.prototux.nothingeven.core.data.notes.OutboxEntry
import net.prototux.nothingeven.core.data.notes.TheirCopy
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.notes.Note
import net.prototux.nothingeven.core.providers.notes.NoteWrite
import net.prototux.nothingeven.core.providers.notes.NotesBackend
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** A note waiting for the user's notes back-end, as the Notes screen lists it under "Not synced" (D40). */
data class UnsyncedNote(
    /** This device's note id (the `note` table). */
    val id: Long,
    val title: String,
    val body: String,
    val meantFor: String,
    /** The back-end's last refusal, for the user. */
    val reason: String,
    val attempts: Int,
    val queuedAt: Instant,
    val lastAttempt: Instant?,
    /** The back-end's note that clashes (same title, other text); null while the note simply waits. */
    val conflict: TheirCopy?,
)

/** The user's ways out for an unsynced note. */
enum class UnsyncedChoice {
    /** Send it as a note of its own, even next to a clashing one. */
    SendAsNew,

    /** Drop this device's copy (a clashing note on the back-end stays as it is). */
    Discard,

    /** Keep it on this device only: it stays in the local notes and leaves the list. */
    KeepOnDevice,
}

/** What an attempt to send one note came to. */
sealed interface SendOutcome {
    /** On the back-end now; this device's copy is gone. */
    data object Sent : SendOutcome

    /** The back-end already had it word for word (an earlier answer was lost): this device's copy is gone. */
    data object AlreadyThere : SendOutcome

    /** The back-end has another note of that title: kept, shown as a conflict, the user decides. */
    data object Conflict : SendOutcome

    /** The user's back-end is this device's notes table: nothing to send. */
    data object OnThisDevice : SendOutcome

    /** [unreachable]: no answer at all (offline, DNS, timeout), as opposed to a refusal. */
    data class Failed(val reason: String, val unreachable: Boolean = false) : SendOutcome
}

/**
 * The "Not synced" list of D40: notes the user's back-end refused (a voice draft, a transcript, see [fileNote])
 * wait in this device's notes table ([store]) and are sent again
 * - automatically, with an exponential back-off per note ([BACKOFF_BASE] doubling up to [BACKOFF_MAX], from the
 *   last refusal),
 * - sooner when the back-end shows it is back: a successful call through an [observe]d back-end, or the network
 *   coming back ([run]'s `online`). Such a signal shortens every wait to at most [RECOVERY_GAP], so a back-end
 *   that answers but keeps refusing one note is not hammered;
 * - at once on the user's "Send again" ([sendAgain]).
 *
 * Before sending, the back-end's notes are read: a note with the same title and text is already there (an
 * earlier answer was lost) and this device's copy goes; the same title with another text is a conflict, kept
 * with their copy for the user ([choose]). Nothing is ever merged. [backend] is the user's back-end as
 * `[notes]` names it now, not [observe]d (its own sends must not count as a recovery).
 */
class UnsyncedNotes(
    private val store: NoteOutboxStore,
    private val backend: suspend () -> NotesBackend?,
    private val clock: Clock = Clock.System,
    private val log: (String) -> Unit = {},
) {
    private val lock = Mutex()
    private val state = MutableStateFlow<List<UnsyncedNote>>(emptyList())

    /** Oldest first; read again after every change made here ([refresh] for changes made elsewhere). */
    val entries: StateFlow<List<UnsyncedNote>> = state.asStateFlow()

    /** Wakes [run]: a note was kept, or (with [recovered]) the back-end is back. */
    private val wake = Channel<Unit>(Channel.CONFLATED)

    /**
     * When the back-end last showed it is back. Every note last tried before then waits at most [RECOVERY_GAP];
     * cleared once each of them has had a try after it, so the signal is not lost to a note tried a moment ago.
     */
    @Volatile
    private var recoveredAt: Instant? = null

    suspend fun refresh() {
        lock.withLock { publish() }
    }

    /**
     * Keeps a note [meantFor] refused (because of [reason]) on this device and lists it; returns this device's
     * copy. Throws when the database does (the caller reports the note as lost).
     */
    suspend fun keep(title: String, body: String, meantFor: String, reason: String): Note {
        val kept = lock.withLock {
            store.keep(title, body, pinned = false, meantFor = meantFor, reason = reason, at = clock.now()).also { publish() }
        }
        wake.trySend(Unit)
        return kept.toNote()
    }

    /** The user's "Send again": now, whatever the back-off. */
    suspend fun sendAgain(id: Long): SendOutcome = lock.withLock {
        val entry = store.all().firstOrNull { it.note.id == id } ?: return@withLock SendOutcome.Failed("no such unsynced note")
        send(listOf(entry), checkClash = true).getValue(id).also { publish() }
    }

    /** The user's decision on a waiting or conflicting note. */
    suspend fun choose(id: Long, choice: UnsyncedChoice): SendOutcome? = lock.withLock {
        val entry = store.all().firstOrNull { it.note.id == id } ?: return@withLock null
        val outcome = when (choice) {
            UnsyncedChoice.SendAsNew -> send(listOf(entry), checkClash = false).getValue(id)
            UnsyncedChoice.Discard -> null.also { store.sent(id) }
            UnsyncedChoice.KeepOnDevice -> null.also { store.release(id) }
        }
        publish()
        outcome
    }

    /** A call to the user's back-end succeeded: it is back, so waiting notes go sooner. */
    fun backendAnswered() {
        recoveredAt = clock.now()
        wake.trySend(Unit)
    }

    /** [b] reporting each successful call through [backendAnswered]; for the back-end the Notes feature uses. */
    fun observe(b: NotesBackend): NotesBackend = object : NotesBackend by b {
        override suspend fun list(): ProviderResult<List<Note>> = b.list().also { if (it is ProviderResult.Ok) backendAnswered() }

        override suspend fun create(title: String, body: String, pinned: Boolean): NoteWrite = b.create(title, body, pinned).answered()

        override suspend fun update(base: Note, title: String, body: String, pinned: Boolean): NoteWrite = b.update(base, title, body, pinned).answered()

        override suspend fun delete(base: Note): NoteWrite = b.delete(base).answered()

        // A conflict is an answer too: the back-end is reachable.
        private fun NoteWrite.answered(): NoteWrite = also { if (it !is NoteWrite.Failed) backendAnswered() }
    }

    /**
     * Sends waiting notes when they are due, until cancelled (the app graph runs it for the app's lifetime).
     * [online] is the platform's connectivity: a false-to-true change counts as a recovery.
     */
    suspend fun run(online: Flow<Boolean> = emptyFlow()) {
        coroutineScope {
            launch {
                var was: Boolean? = null
                online.collect { up ->
                    if (up && was == false) backendAnswered()
                    was = up
                }
            }
            while (true) {
                try {
                    lock.withLock { publish() }
                    val wait = lock.withLock { nextDue(clock.now()) }
                    if (wait == null) wake.receive() else withTimeoutOrNull(wait.coerceAtLeast(Duration.ZERO)) { wake.receive() }
                    retryDue()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // The database failed; the notes are still in it. Try again later rather than spin.
                    log("notes: the unsynced notes could not be read or updated (${e::class.simpleName}); trying again in $BACKOFF_BASE")
                    delay(BACKOFF_BASE)
                }
            }
        }
    }

    /** One pass over the notes due now. */
    internal suspend fun retryDue() {
        lock.withLock {
            val now = clock.now()
            val due = store.all().filter { it.conflict == null && isDue(it, now) }
            if (due.isNotEmpty()) {
                val outcomes = send(due, checkClash = true)
                val sent = outcomes.values.count { it == SendOutcome.Sent || it == SendOutcome.AlreadyThere }
                if (sent > 0) log("notes: $sent unsynced note(s) reached the notes back-end")
                publish()
            }
            val since = recoveredAt
            if (since != null && store.all().none { it.conflict == null && it.triedAt < since }) recoveredAt = null
        }
    }

    /** Called with [lock] held. */
    private suspend fun send(entries: List<OutboxEntry>, checkClash: Boolean): Map<Long, SendOutcome> {
        val now = clock.now()
        val b = backend() ?: return entries.failAll(NO_BACKEND, unreachable = false, now)
        if (b.onThisDevice) {
            // The user moved to this device's notes: the notes are where they belong.
            entries.forEach { store.release(it.note.id) }
            return entries.associate { it.note.id to SendOutcome.OnThisDevice }
        }
        val theirs = if (!checkClash) {
            emptyList()
        } else {
            when (val l = attemptList { b.list() }) {
                is ProviderResult.Ok -> l.value
                is ProviderResult.Failed -> return entries.failAll(l.error.message, l.error is ProviderError.Network, now)
            }
        }
        val out = LinkedHashMap<Long, SendOutcome>()
        for ((i, e) in entries.withIndex()) {
            val outcome = sendOne(b, e, theirs, now)
            out[e.note.id] = outcome
            // An unreachable back-end would fail the rest just the same: they wait (backing off) for the next pass.
            if (outcome is SendOutcome.Failed && outcome.unreachable) return out + entries.drop(i + 1).failAll(outcome.reason, true, now)
        }
        return out
    }

    /** Every attempt counts, so a note that cannot go waits longer each time instead of being retried at once. */
    private suspend fun List<OutboxEntry>.failAll(reason: String, unreachable: Boolean, now: Instant): Map<Long, SendOutcome> {
        forEach { store.failed(it.note.id, reason, now) }
        return associate { it.note.id to SendOutcome.Failed(reason, unreachable) }
    }

    private suspend fun sendOne(b: NotesBackend, e: OutboxEntry, theirs: List<Note>, now: Instant): SendOutcome {
        val n = e.note
        val clash = theirs.firstOrNull { it.title.trim() == n.title.trim() }
        if (clash != null && clash.body.trim() == n.body.trim()) {
            store.sent(n.id)
            return SendOutcome.AlreadyThere
        }
        if (clash != null) return conflict(n.id, clash, now)
        return when (val w = attemptWrite { b.create(n.title, n.body, n.pinned) }) {
            is NoteWrite.Saved -> SendOutcome.Sent.also { store.sent(n.id) }
            is NoteWrite.Conflict -> w.current?.let { conflict(n.id, it, now) } ?: failed(n.id, "the notes back-end refused it as a conflict", now, unreachable = false)
            is NoteWrite.Failed -> failed(n.id, w.error.message, now, unreachable = w.error is ProviderError.Network)
        }
    }

    private suspend fun conflict(id: Long, theirs: Note, now: Instant): SendOutcome {
        store.conflict(id, TheirCopy(theirs.id, theirs.title, theirs.body), "the notes back-end has another note called '${theirs.title}'", now)
        return SendOutcome.Conflict
    }

    private suspend fun failed(id: Long, reason: String, now: Instant, unreachable: Boolean): SendOutcome {
        store.failed(id, reason, now)
        return SendOutcome.Failed(reason, unreachable)
    }

    private fun isDue(e: OutboxEntry, now: Instant): Boolean = now - e.triedAt >= waitFor(e)

    /** The back-off, cut to [RECOVERY_GAP] for a note last tried before the back-end showed it is back. */
    private fun waitFor(e: OutboxEntry): Duration {
        val since = recoveredAt
        return backoff(e.attempts).let { if (since != null && e.triedAt < since) minOf(it, RECOVERY_GAP) else it }
    }

    /** Until the earliest automatic attempt; null when nothing waits for one (empty, or only conflicts). */
    private suspend fun nextDue(now: Instant): Duration? = store.all().filter { it.conflict == null }
        .minOfOrNull { it.triedAt + waitFor(it) - now }

    private val OutboxEntry.triedAt: Instant get() = lastAttempt ?: queuedAt

    /** Called with [lock] held. */
    private suspend fun publish() {
        state.value = store.all().map { e ->
            UnsyncedNote(e.note.id, e.note.title, e.note.body, e.meantFor, e.reason, e.attempts, e.queuedAt, e.lastAttempt, e.conflict)
        }
    }

    companion object {
        /** Ours: the first retry comes this long after the refusal, then the wait doubles. */
        val BACKOFF_BASE: Duration = 30.seconds

        /** Ours: the longest wait between automatic attempts. */
        val BACKOFF_MAX: Duration = 30.minutes

        /** Ours: once the back-end answers again, no note waits longer than this. */
        val RECOVERY_GAP: Duration = 1.minutes

        const val NO_BACKEND = "no notes back-end is set up"

        /** The wait after [attempts] retries (the first refusal is not counted in [OutboxEntry.attempts]). */
        fun backoff(attempts: Int): Duration {
            var wait = BACKOFF_BASE
            repeat(attempts.coerceAtMost(MAX_DOUBLINGS)) { wait *= 2 }
            return minOf(wait, BACKOFF_MAX)
        }

        private const val MAX_DOUBLINGS = 16
    }
}

/** This device's copy as the notes back-ends show it (`LocalNotes` ids and revisions). */
private fun OutboxEntry.toNote(): Note = Note(note.id.toString(), note.title, note.body, note.pinned, note.modified, note.revision.toString())
