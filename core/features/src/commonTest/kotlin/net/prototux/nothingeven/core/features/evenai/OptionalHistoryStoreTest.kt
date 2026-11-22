package net.prototux.nothingeven.core.features.evenai

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.features.T0
import net.prototux.nothingeven.core.features.evenai.history.AiTurnRecord
import net.prototux.nothingeven.core.features.evenai.history.MemoryHistoryStore
import net.prototux.nothingeven.core.features.evenai.history.OptionalHistoryStore
import net.prototux.nothingeven.core.providers.ProviderSet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

class OptionalHistoryStoreTest {
    private val saved = MemoryHistoryStore()
    private var keep = false
    private val store = OptionalHistoryStore(saved) { keep }

    @Test
    fun withSaveHistoryOffATypedQuestionIsNotSavedButStillPaged() = runTest {
        val deps = EvenAiDeps(history = store, services = { AssistantServices(llm = FakeLlm(FakeLlm.text("Eight."))) })
        PhoneAsk(deps, ProviderSet.Empty).ask("What time is it?", EvenAiSettings()).toList()

        assertTrue(saved.sessions(limit = 10).isEmpty(), "nothing reaches the saved store")
        val session = store.sessions(limit = 10).single()
        assertEquals("Eight.", store.turns(session.id).single().answer, "kept in memory for this run")
    }

    @Test
    fun aSessionStaysWhereItStartedAndBothAreListedNewestFirst() = runTest {
        keep = true
        val kept = store.newSession(T0)
        keep = false
        val forgotten = store.newSession(T0 + 1.minutes)
        keep = true
        for (s in listOf(kept, forgotten)) store.saveTurn(AiTurnRecord(store.newTurn(s, T0), s, T0, "q$s", "a"))

        assertEquals(listOf(kept), saved.sessions(limit = 10).map { it.id })
        assertEquals(listOf(forgotten, kept), store.sessions(limit = 10).map { it.id })
        assertEquals(listOf(kept), store.sessions(before = forgotten, limit = 10).map { it.id })
        assertEquals(listOf(forgotten), store.sessions(after = kept, limit = 1).map { it.id })
        val turn = store.turns(forgotten).single()
        assertEquals(turn, store.turn(turn.id))
        store.deleteSession(forgotten)
        assertEquals(listOf(kept), store.sessions(limit = 10).map { it.id })
    }
}
