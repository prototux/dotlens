package net.prototux.nothingeven.core.features.evenai

import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.data.db.JvmDatabase
import net.prototux.nothingeven.core.device.AiPrompt
import net.prototux.nothingeven.core.features.evenai.history.AiTurnRecord
import net.prototux.nothingeven.core.features.evenai.history.DbHistoryStore
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** The database store behaves like [MemoryHistoryStore] for everything the feature and its pager use. */
class DbHistoryStoreTest {
    private val db = JvmDatabase.open(null, EmptyCoroutineContext)
    private val store = DbHistoryStore(db.history)
    private val t0 = Instant.parse("2026-11-22T10:00:00Z")

    @AfterTest
    fun close() = db.close()

    @Test
    fun turnsSessionsAndPagingMatchTheMemoryStore() = runTest {
        val empty = store.newSession(t0)
        val s1 = store.newSession(t0)
        val a = store.newTurn(s1, t0)
        val b = store.newTurn(s1, t0 + 1.minutes)
        assertEquals(a + 1, b, "ids handed out are not reused before they are saved")
        store.saveTurn(AiTurnRecord(a, s1, t0, "weather?", "Sunny"))
        store.saveTurn(AiTurnRecord(a, s1, t0, "weather?", "Sunny, 18 °C"))
        store.saveTurn(AiTurnRecord(b, s1, t0 + 1.minutes, "and tomorrow?", failed = AiPrompt.ServerError))
        val s2 = store.newSession(t0 + 5.minutes)
        val c = store.newTurn(s2, t0 + 5.minutes)
        store.saveTurn(AiTurnRecord(c, s2, t0 + 5.minutes, "time?", "10:05"))

        assertEquals(listOf("Sunny, 18 °C", ""), store.turns(s1).map { it.answer })
        assertEquals(AiPrompt.ServerError, store.turn(b)!!.failed)
        val first = store.session(s1)!!
        assertEquals("weather?", first.title)
        assertEquals(2, first.turns)
        assertEquals(t0 + 1.minutes, first.endedAt)
        assertNull(store.session(empty), "a session without a saved turn is left out")
        assertEquals(listOf(s2, s1), store.sessions(limit = 10).map { it.id })
        assertEquals(listOf(s1), store.sessions(before = s2, limit = 10).map { it.id })
        assertEquals(listOf(s2), store.sessions(after = s1, limit = 10).map { it.id })
        assertEquals(listOf(s2), store.sessions(limit = 1).map { it.id })

        store.deleteTurn(a)
        assertEquals(listOf(b), store.turns(s1).map { it.id })
        store.deleteSession(s1)
        assertEquals(listOf(s2), store.sessions(limit = 10).map { it.id })
        assertEquals(c + 1, store.newTurn(s2, t0), "after deletes, ids still grow")
    }

    @Test
    fun aPopupClosedWithoutAQuestionWritesNoSession() = runTest {
        val unused = store.newSession(t0)
        val s = store.newSession(t0 + 1.minutes)
        assertEquals(0, db.history.lastSessionId(), "nothing is written before a turn is saved")
        val t = store.newTurn(s, t0 + 1.minutes)
        store.saveTurn(AiTurnRecord(t, s, t0 + 1.minutes, "time?", "10:01"))
        assertEquals(s, db.history.lastSessionId())
        assertNull(db.history.session(unused), "the empty popup left no row")
        assertEquals(t0 + 1.minutes, store.session(s)!!.startedAt)
        assertEquals(s + 1, store.newSession(t0), "a reserved id is not handed out twice")
    }
}
