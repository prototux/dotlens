package net.prototux.nothingeven.core.features.evenai

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.AiTrigger
import net.prototux.nothingeven.core.device.audio.Pcm16k
import net.prototux.nothingeven.core.features.evenai.FakeMic.Companion.LOUD
import net.prototux.nothingeven.core.features.evenai.FakeMic.Companion.block
import net.prototux.nothingeven.core.features.evenai.backend.AssistantEvent
import net.prototux.nothingeven.core.features.evenai.backend.AssistantFailure
import net.prototux.nothingeven.core.features.evenai.backend.ChatDelta
import net.prototux.nothingeven.core.features.evenai.backend.ChatMessage
import net.prototux.nothingeven.core.features.evenai.backend.PipelineBackend
import net.prototux.nothingeven.core.features.evenai.backend.PipelineConfig
import net.prototux.nothingeven.core.features.evenai.backend.PipelineServices
import net.prototux.nothingeven.core.features.evenai.backend.ToolCall
import net.prototux.nothingeven.core.features.evenai.tools.DeviceTools
import net.prototux.nothingeven.core.features.evenai.tools.ToolArgs
import net.prototux.nothingeven.core.features.evenai.tools.ToolResult
import net.prototux.nothingeven.core.features.evenai.tools.ToolSpec
import net.prototux.nothingeven.core.providers.ProviderError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class PipelineBackendTest {
    private val wake = AiTrigger(AiTrigger.Kind.LongPress)

    /** Records calls; every tool says what it did. */
    private class RecordingTools(vararg names: String) : DeviceTools {
        val calls = mutableListOf<Pair<String, ToolArgs>>()
        override val specs = names.map { ToolSpec(it, "test tool") }

        override suspend fun call(name: String, args: ToolArgs): ToolResult {
            calls += name to args
            return ToolResult.ok("$name done")
        }
    }

    /** One second of speech then silence, at the microphone's pace (100 ms blocks). */
    private fun speech(): Flow<Pcm16k> = flow {
        (List(10) { block(LOUD) } + List(10) { block(0) }).forEach {
            delay(100.milliseconds)
            emit(it)
        }
    }

    private fun backend(
        stt: FakeStt? = FakeStt(),
        llm: FakeLlm? = null,
        context: List<ChatMessage> = emptyList(),
        config: PipelineConfig = PipelineConfig(),
    ) = PipelineBackend(
        services = { PipelineServices(stt, llm) },
        config = { config },
        context = { context },
        localTime = { "2026-11-22 08:00" },
    )

    @Test
    fun aSpokenQuestionIsTranscribedAndAnsweredInStreamedPieces() = runTest {
        val llm = FakeLlm(FakeLlm.text("It is ", "eight."))
        val stt = FakeStt()
        val context = listOf(ChatMessage.User("Hi"), ChatMessage.Assistant("Hello"))
        // An interim upload after 1 s of speech gives the live question.
        val events = backend(stt, llm, context, PipelineConfig(interimEvery = 1.seconds)).session(wake, speech(), RecordingTools()).toList()
        assertEquals(
            listOf(
                AssistantEvent.Question("What", final = false),
                AssistantEvent.Question("What time is it?", final = true),
                AssistantEvent.Thinking,
                AssistantEvent.Answer("It is "),
                AssistantEvent.Answer("eight."),
                AssistantEvent.Done(),
            ),
            events,
        )
        assertEquals(2, stt.uploads)
        val sent = llm.requests.single().messages
        assertTrue((sent.first() as ChatMessage.System).text.contains("Current local time: 2026-11-22 08:00."))
        assertEquals(listOf(ChatMessage.User("Hi"), ChatMessage.Assistant("Hello"), ChatMessage.User("What time is it?")), sent.drop(1))
    }

    @Test
    fun aToolCallRunsAndTheModelAnswersFromItsResult() = runTest {
        val call = ToolCall("c1", "g2_battery", ToolArgs())
        val llm = FakeLlm(listOf(ChatDelta.Call(call)), FakeLlm.text("Both lenses are at 80%."))
        val tools = RecordingTools("g2_battery")
        val events = backend(llm = llm).ask("How is my battery?", tools).toList()
        assertEquals(listOf("g2_battery"), tools.calls.map { it.first })
        assertEquals(AssistantEvent.Answer("Both lenses are at 80%."), events[events.size - 2])
        val second = llm.requests[1].messages
        assertEquals(ChatMessage.ToolResult("c1", "g2_battery done"), second.last())
        assertEquals(listOf("g2_battery"), llm.requests[0].tools.map { it.name })
    }

    @Test
    fun theLastRoundOffersNoTools() = runTest {
        val call = ChatDelta.Call(ToolCall("c", "g2_battery", ToolArgs()))
        val llm = FakeLlm(listOf(call), listOf(call), listOf(call), FakeLlm.text("Done."))
        backend(llm = llm).ask("loop", RecordingTools("g2_battery")).toList()
        assertEquals(listOf(1, 1, 1, 0), llm.requests.map { it.tools.size })
    }

    @Test
    fun aVoiceIntentRunsItsToolWithoutTheModel() = runTest {
        val llm = FakeLlm()
        val tools = RecordingTools("g2_task_add", "g2_brightness")
        val events = backend(llm = llm).ask("Remember to buy milk", tools).toList()
        assertEquals("g2_task_add" to ToolArgs.of("text" to "buy milk"), tools.calls.single())
        assertEquals(AssistantEvent.Answer("G2_task_add done."), events[1])
        assertTrue(llm.requests.isEmpty())

        backend(llm = llm).ask("brighter", tools).toList()
        assertEquals(ToolArgs.of("step" to 25), tools.calls.last().second)
    }

    @Test
    fun anIntentWithoutItsToolGoesToTheModel() = runTest {
        val llm = FakeLlm(FakeLlm.text("Noted."))
        backend(llm = llm).ask("Remember to buy milk", RecordingTools()).toList()
        assertEquals(1, llm.requests.size)
    }

    @Test
    fun failuresAreReportedNotThrown() = runTest {
        val noStt = backend(stt = null).session(wake, speech(), RecordingTools()).toList()
        assertEquals(AssistantFailure.SpeechServer, assertIs<AssistantEvent.Failed>(noStt.single()).failure)

        val sttDown = backend(stt = FakeStt(fail = true)).session(wake, speech(), RecordingTools()).toList()
        assertEquals(AssistantFailure.SpeechServer, assertIs<AssistantEvent.Failed>(sttDown.last()).failure)

        val silence = backend().session(wake, flowOf(*List(130) { block(0) }.toTypedArray()), RecordingTools()).toList()
        assertEquals(AssistantFailure.NothingHeard, assertIs<AssistantEvent.Failed>(silence.single()).failure)

        val llmDown = FakeLlm(listOf(ChatDelta.Failed(ProviderError.Network("refused"))))
        val down = backend(llm = llmDown).ask("Hi", RecordingTools()).toList()
        assertEquals(AssistantFailure.AiServer, assertIs<AssistantEvent.Failed>(down.last()).failure)
    }
}
