package net.prototux.nothingeven.core.features.notes

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.data.notes.NoteOutboxStore
import net.prototux.nothingeven.core.data.notes.OutboxEntry
import net.prototux.nothingeven.core.data.notes.StoredNote
import net.prototux.nothingeven.core.data.notes.TheirCopy
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.notes.Note
import net.prototux.nothingeven.core.providers.notes.NoteWrite
import net.prototux.nothingeven.core.providers.notes.NotesBackend
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** [NoteOutboxStore] in memory, like the `note_outbox` join. */
class MemoryOutbox : NoteOutboxStore {
    val rows = mutableListOf<OutboxEntry>()
    val localNotes = mutableListOf<StoredNote>()
    private var nextId = 1L

    override suspend fun all() = rows.toList()

    override suspend fun keep(title: String, body: String, pinned: Boolean, meantFor: String, reason: String, at: Instant): OutboxEntry {
        val n = StoredNote(nextId++, title, body, pinned, at, at, 1)
        localNotes += n
        return OutboxEntry(n, meantFor, reason, 0, at, null).also { rows += it }
    }

    override suspend fun failed(noteId: Long, reason: String, at: Instant) =
        update(noteId) { it.copy(reason = reason, attempts = it.attempts + 1, lastAttempt = at) }

    override suspend fun conflict(noteId: Long, theirs: TheirCopy, reason: String, at: Instant) =
        update(noteId) { it.copy(reason = reason, attempts = it.attempts + 1, lastAttempt = at, conflict = theirs) }

    override suspend fun sent(noteId: Long) {
        rows.removeAll { it.note.id == noteId }
        localNotes.removeAll { it.id == noteId }
    }

    override suspend fun release(noteId: Long) {
        rows.removeAll { it.note.id == noteId }
    }

    private fun update(id: Long, f: (OutboxEntry) -> OutboxEntry) {
        val i = rows.indexOfFirst { it.note.id == id }
        if (i >= 0) rows[i] = f(rows[i])
    }
}

/** A back-end that is [up] or unreachable (a network error for every call), with [MemoryNotes] behind it. */
class SwitchedNotes(var up: Boolean = false, val store: MemoryNotes = MemoryNotes()) : NotesBackend by store {
    override val name = "CalDAV dav.example"
    var creates = 0
    private val offline = ProviderError.Network("dav.example: ConnectException")

    override suspend fun list(): ProviderResult<List<Note>> = if (up) store.list() else ProviderResult.Failed(offline)

    override suspend fun create(title: String, body: String, pinned: Boolean): NoteWrite {
        creates++
        return if (up) store.create(title, body, pinned) else NoteWrite.Failed(offline)
    }
}

class UnsyncedNotesTest {
    private val outbox = MemoryOutbox()
    private val server = SwitchedNotes()

    private fun TestScope.clock() = object : Clock {
        override fun now() = Instant.fromEpochMilliseconds(1_800_000_000_000L + testScheduler.currentTime)
    }

    private fun TestScope.queue(backend: NotesBackend? = server) = UnsyncedNotes(outbox, { backend }, clock())

    private fun TestScope.advance(d: Duration) {
        testScheduler.advanceTimeBy(d)
        testScheduler.runCurrent()
    }

    @Test
    fun aRefusedNoteIsListedAndSentAgainWithABackOff() = runTest {
        val q = queue()
        backgroundScope.launch { q.run() }
        testScheduler.runCurrent()
        q.keep("Gate code", "4711", "CalDAV dav.example", "offline")
        assertEquals(listOf("Gate code"), q.entries.value.map { it.title })
        advance(UnsyncedNotes.BACKOFF_BASE - 1.seconds)
        assertEquals(0, server.creates, "not sent again straight after the refusal")
        advance(1.seconds)
        assertEquals(0, server.creates, "the list failed first, so no create")
        assertEquals(1, q.entries.value.single().attempts)
        // The next wait is twice as long.
        advance(UnsyncedNotes.BACKOFF_BASE * 2 - 1.seconds)
        assertEquals(1, q.entries.value.single().attempts)
        server.up = true
        advance(1.seconds)
        assertTrue(q.entries.value.isEmpty())
        assertEquals(listOf("Gate code"), server.store.notes.map { it.title })
        assertTrue(outbox.localNotes.isEmpty(), "this device's copy goes once it is on the back-end")
    }

    @Test
    fun aSuccessfulCallOrTheNetworkComingBackSendsWaitingNotesSooner() = runTest {
        val online = MutableStateFlow(true)
        val q = queue()
        backgroundScope.launch { q.run(online) }
        testScheduler.runCurrent()
        q.keep("a", "1", "x", "offline")
        repeat(4) { advance(UnsyncedNotes.backoff(it)) } // four failed retries: the next wait is 8 min
        assertEquals(4, q.entries.value.single().attempts)
        server.up = true
        advance(UnsyncedNotes.RECOVERY_GAP)
        assertEquals(1, q.entries.value.size, "nothing yet: no sign of the back-end")
        // A call the Notes feature made through the observed back-end succeeded.
        q.observe(server).list()
        testScheduler.runCurrent()
        assertTrue(q.entries.value.isEmpty())

        server.up = false
        q.keep("b", "2", "x", "offline")
        repeat(4) { advance(UnsyncedNotes.backoff(it)) }
        online.value = false
        testScheduler.runCurrent()
        server.up = true
        advance(UnsyncedNotes.RECOVERY_GAP)
        assertEquals(1, q.entries.value.size, "nothing yet: the back-off runs")
        online.value = true
        testScheduler.runCurrent()
        assertTrue(q.entries.value.isEmpty(), "the network came back")
    }

    @Test
    fun aRecoveryReachesANoteTriedMomentsBeforeIt() = runTest {
        val online = MutableStateFlow(true)
        val q = queue()
        backgroundScope.launch { q.run(online) }
        testScheduler.runCurrent()
        q.keep("a", "1", "x", "offline")
        repeat(5) { advance(UnsyncedNotes.backoff(it)) } // five failed retries: the next wait is 16 min
        assertEquals(5, q.entries.value.single().attempts)
        advance(30.seconds)
        online.value = false
        testScheduler.runCurrent()
        server.up = true
        online.value = true // the network is back 30 s after the last try: too soon for the forced pass
        testScheduler.runCurrent()
        assertEquals(1, q.entries.value.size)
        advance(UnsyncedNotes.RECOVERY_GAP - 30.seconds)
        assertTrue(q.entries.value.isEmpty(), "sent within the recovery gap of its last try, not after 16 min")
    }

    @Test
    fun aRecoverySignalDoesNotHammerANoteTheBackEndKeepsRefusing() = runTest {
        val refusing = object : NotesBackend by MemoryNotes() {
            override val name = "picky"
            var creates = 0
            override suspend fun create(title: String, body: String, pinned: Boolean): NoteWrite =
                NoteWrite.Failed(ProviderError.Http(413, "too large")).also { creates++ }
        }
        val q = queue(refusing)
        backgroundScope.launch { q.run() }
        q.keep("big", "x".repeat(10), "x", "too large")
        advance(UnsyncedNotes.BACKOFF_BASE)
        assertEquals(1, refusing.creates)
        repeat(20) {
            q.backendAnswered()
            advance(1.seconds)
        }
        assertEquals(1, refusing.creates, "within the recovery gap of the last attempt")
        q.backendAnswered()
        advance(UnsyncedNotes.RECOVERY_GAP)
        assertEquals(2, refusing.creates)
    }

    @Test
    fun aNoteAlreadyOnTheBackEndIsNotSentTwiceAndAClashIsAConflict() = runTest {
        server.up = true
        server.store.notes += Note("j/1.ics", "Gate code", "4711", false, Instant.fromEpochSeconds(0), "e1")
        server.store.notes += Note("j/2.ics", "Groceries", "milk", false, Instant.fromEpochSeconds(0), "e2")
        val q = queue()
        val same = q.keep("Gate code", "4711", "x", "timeout")
        val clash = q.keep("Groceries", "milk, eggs", "x", "timeout")
        assertEquals(SendOutcome.AlreadyThere, q.sendAgain(same.id.toLong()))
        assertEquals(SendOutcome.Conflict, q.sendAgain(clash.id.toLong()))
        val conflict = q.entries.value.single()
        assertEquals(TheirCopy("j/2.ics", "Groceries", "milk"), conflict.conflict)
        assertEquals(2, server.store.notes.size, "nothing written, nothing merged")
        // A conflict is never retried by itself.
        backgroundScope.launch { q.run() }
        advance(1.hours)
        assertEquals(1, q.entries.value.size)
        assertEquals(SendOutcome.Sent, q.choose(conflict.id, UnsyncedChoice.SendAsNew))
        assertEquals(listOf("milk", "4711", "milk, eggs").sorted(), server.store.notes.map { it.body }.sorted())
        assertTrue(q.entries.value.isEmpty())
    }

    @Test
    fun theUserCanDropANoteOrKeepItOnThisDevice() = runTest {
        val q = queue()
        val a = q.keep("a", "1", "x", "offline")
        val b = q.keep("b", "2", "x", "offline")
        assertNull(q.choose(a.id.toLong(), UnsyncedChoice.Discard))
        assertNull(q.choose(b.id.toLong(), UnsyncedChoice.KeepOnDevice))
        assertTrue(q.entries.value.isEmpty())
        assertEquals(listOf("b"), outbox.localNotes.map { it.title }, "dropped: gone; kept: still on this device")
    }

    @Test
    fun anUnreachableBackEndFailsTheWholePassAfterOneTry() = runTest {
        val q = queue()
        repeat(3) { q.keep("n$it", "$it", "x", "offline") }
        server.up = false
        val listOk = object : NotesBackend by server {
            override suspend fun list() = ProviderResult.Ok(emptyList<Note>())
        }
        val probing = UnsyncedNotes(outbox, { listOk }, clock())
        advance(UnsyncedNotes.BACKOFF_BASE)
        probing.retryDue()
        assertEquals(1, server.creates, "one create, then the rest wait")
        assertEquals(listOf(1, 1, 1), outbox.rows.map { it.attempts }, "every note backs off")
    }

    @Test
    fun withoutABackEndOrWithTheLocalOneNothingSpins() = runTest {
        val none = queue(backend = null)
        backgroundScope.launch { none.run() }
        none.keep("a", "1", "x", "no notes back-end is set up")
        advance(UnsyncedNotes.BACKOFF_BASE * 10)
        assertTrue(outbox.rows.single().attempts in 1..4, "backed off: ${outbox.rows.single().attempts}")
        val thisDevice = object : NotesBackend by MemoryNotes() {
            override val onThisDevice = true
        }
        val local = UnsyncedNotes(outbox, { thisDevice }, clock())
        assertEquals(SendOutcome.OnThisDevice, local.sendAgain(outbox.rows.single().note.id))
        assertEquals(listOf("a"), outbox.localNotes.map { it.title })
        assertTrue(outbox.rows.isEmpty())
    }

    @Test
    fun aDraftTheBackEndRefusesLandsInTheList() = runTest {
        val q = queue()
        val feature = NotesFeature(NotesDeps({ server }, unsynced = q))
        assertIs<NoteWrite.Saved>(feature.save("Transcript 10:00", "hello"))
        val e = q.entries.value.single()
        assertEquals("CalDAV dav.example", e.meantFor)
        assertTrue("ConnectException" in e.reason)
    }
}
