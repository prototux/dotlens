package net.prototux.nothingeven.core.features.evenai

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.AiPrompt
import net.prototux.nothingeven.core.features.evenai.history.MemoryHistoryStore
import net.prototux.nothingeven.core.providers.ProviderSet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PhoneAskTest {
    @Test
    fun aTypedQuestionStreamsTheAnswerAndIsSavedWithoutGlasses() = runTest {
        val history = MemoryHistoryStore()
        val llm = FakeLlm(FakeLlm.text("It is ", "eight."))
        val deps = EvenAiDeps(history = history, services = { AssistantServices(llm = llm) })
        val out = PhoneAsk(deps, ProviderSet.Empty).ask("What time is it?", EvenAiSettings()).toList()

        assertEquals(listOf(AskProgress.Reply("It is "), AskProgress.Reply("eight."), AskProgress.Done(null, onGlasses = false)), out)
        assertTrue(llm.requests.single().tools.isEmpty(), "no device tools without the glasses")
        val turn = history.turns(history.sessions(limit = 1).single().id).single()
        assertEquals("What time is it?" to "It is eight.", turn.question to turn.answer)
    }

    @Test
    fun anUnreachableLapinFallsBackToThePipelineAndAMissingModelIsReported() = runTest {
        val history = MemoryHistoryStore()
        val lapin = FakeRemote(unreachable = true)
        val llm = FakeLlm(FakeLlm.text("Hi."))
        val deps = EvenAiDeps(history = history, services = { AssistantServices(llm = llm) }, backends = mapOf(BackendChoice.Lapin to lapin))
        val out = PhoneAsk(deps, ProviderSet.Empty).ask("hello", EvenAiSettings(backend = BackendChoice.Lapin)).toList()
        assertEquals(1, lapin.sessions)
        assertEquals(AskProgress.Done(null, onGlasses = false), out.last())
        assertTrue(AskProgress.Reply("Hi.") in out)

        val none = PhoneAsk(EvenAiDeps(history = history), ProviderSet.Empty).ask("hello", EvenAiSettings()).toList()
        val done = none.single() as AskProgress.Done
        assertTrue(done.error!!.contains("no language model provider"), done.error)
        val failed = history.sessions(limit = 1).single()
        assertEquals(AiPrompt.AiServerError, history.turns(failed.id).single().failed)
    }
}
