package net.prototux.nothingeven.core.features.evenai

import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.HistoryDirection
import net.prototux.nothingeven.core.device.HistoryItem
import net.prototux.nothingeven.core.device.HistoryQuery
import net.prototux.nothingeven.core.features.T0
import net.prototux.nothingeven.core.features.evenai.history.AiTurnRecord
import net.prototux.nothingeven.core.features.evenai.history.HistoryPager
import net.prototux.nothingeven.core.features.evenai.history.HistoryPager.Companion.TOPIC_ANCHOR_BASE
import net.prototux.nothingeven.core.features.evenai.history.MemoryHistoryStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

class HistoryPagerTest {
    private val store = MemoryHistoryStore()
    private val pager = HistoryPager(store, LocalTime { Duration.ZERO })

    /** [sessions] sessions of [turns] turns each, questions "s<i> q<j>". */
    private suspend fun filled(sessions: Int, turns: Int): List<Long> = (1..sessions).map { i ->
        val s = store.newSession(T0 + i.minutes)
        repeat(turns) { j ->
            val t = store.newTurn(s, T0 + i.minutes)
            store.saveTurn(AiTurnRecord(t, s, T0 + i.minutes, "s$i q$j", "a$j"))
        }
        s
    }

    private fun q(direction: HistoryDirection, anchor: Long, max: Int = 2) = HistoryQuery(1, direction, anchor, max)

    private fun titles(items: List<HistoryItem>) = items.map { (it as HistoryItem.Topic).title }

    @Test
    fun anchorZeroListsTheNewestTopicsAndTheyPageOlder() = runTest {
        filled(sessions = 3, turns = 1)
        val first = pager.page(q(HistoryDirection.Latest, 0))
        assertEquals(listOf("s3 q0", "s2 q0"), titles(first.items))
        assertTrue(first.hasOlder)
        assertFalse(first.hasNewer)

        val older = pager.page(q(HistoryDirection.Older, (first.items.last() as HistoryItem.Topic).anchor))
        assertEquals(listOf("s1 q0"), titles(older.items))
        assertFalse(older.hasOlder)
        assertTrue(older.hasNewer)

        val newer = pager.page(q(HistoryDirection.Newer, (older.items.single() as HistoryItem.Topic).anchor))
        assertEquals(listOf("s3 q0", "s2 q0"), titles(newer.items))
    }

    @Test
    fun aTopicAnchorOpensItsRecordsAndARecordIdPagesThem() = runTest {
        val (session) = filled(sessions = 1, turns = 3)
        val topic = pager.page(q(HistoryDirection.Latest, 0)).items.single() as HistoryItem.Topic
        assertEquals(TOPIC_ANCHOR_BASE + session, topic.anchor)
        assertEquals(6, topic.records)

        val latest = pager.page(q(HistoryDirection.Latest, topic.anchor, max = 2))
        assertEquals(listOf("s1 q2", "a2"), latest.items.map { text(it) })
        assertTrue(latest.hasOlder)

        val first = latest.items.first() as HistoryItem.Question
        val older = pager.page(q(HistoryDirection.Older, first.ref.id, max = 10))
        assertEquals(listOf("s1 q0", "a0", "s1 q1", "a1"), older.items.map { text(it) })
        assertEquals(HistoryPager.answerId(first.ref.turn.value), HistoryPager.questionId(first.ref.turn.value) + 1)
        assertEquals(first.ref.turn.value, HistoryPager.turnOf(first.ref.id))
    }

    @Test
    fun anUnknownRecordIsAFailedPage() = runTest {
        assertTrue(pager.page(q(HistoryDirection.Older, 999)).failed)
    }

    private fun text(i: HistoryItem): String = when (i) {
        is HistoryItem.Question -> i.text
        is HistoryItem.Answer -> i.text
        is HistoryItem.Topic -> i.title
    }
}
