package net.prototux.nothingeven.core.sim.evenai

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import net.prototux.nothingeven.core.device.AiTrigger
import net.prototux.nothingeven.core.device.audio.AudioIn
import net.prototux.nothingeven.core.device.audio.Pcm16k
import net.prototux.nothingeven.core.features.FeatureConfigSource
import net.prototux.nothingeven.core.features.FeatureHost
import net.prototux.nothingeven.core.features.FeatureRegistry
import net.prototux.nothingeven.core.features.FeatureState
import net.prototux.nothingeven.core.features.evenai.AssistantServices
import net.prototux.nothingeven.core.features.evenai.BackendChoice
import net.prototux.nothingeven.core.features.evenai.EvenAiConfigs
import net.prototux.nothingeven.core.features.evenai.EvenAiDeps
import net.prototux.nothingeven.core.features.evenai.EvenAiFeature
import net.prototux.nothingeven.core.features.evenai.backend.AssistantBackend
import net.prototux.nothingeven.core.features.evenai.backend.AssistantEvent
import net.prototux.nothingeven.core.features.evenai.backend.ChatDelta
import net.prototux.nothingeven.core.features.evenai.backend.ChatRequest
import net.prototux.nothingeven.core.features.evenai.backend.LlmProvider
import net.prototux.nothingeven.core.features.evenai.history.MemoryHistoryStore
import net.prototux.nothingeven.core.features.evenai.tools.DeviceTools
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.ProviderSet
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.stt.SttOptions
import net.prototux.nothingeven.core.providers.stt.SttProvider
import net.prototux.nothingeven.core.providers.stt.Transcript
import net.prototux.nothingeven.core.providers.stt.Utterance
import net.prototux.nothingeven.core.sim.evenai.EvenAiRig.Companion.STEP
import net.prototux.nothingeven.core.sim.evenai.EvenAiRig.Companion.connected
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * EvenAiFeature on the real G2 driver and the simulated firmware, with fake servers: a spoken turn, the home
 * screen, history pages, a yes/no card, and the 2.3.2 fallback to text. Needs :core:features on the sim's test
 * classpath.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EvenAiFeatureOnSimTest {
    /** Ten loud 100 ms blocks, then silence until cancelled. */
    private class Mic : AudioIn {
        override val name = "sim glasses"

        override fun capture(): Flow<Pcm16k> = flow {
            var n = 0
            while (true) {
                delay(100.milliseconds)
                val level: Short = if (n++ < 10) 8_000 else 0
                emit(Pcm16k(ShortArray(1_600) { if (it % 2 == 0) level else (-level).toShort() }))
            }
        }
    }

    private class Stt(val text: String) : SttProvider {
        override suspend fun transcribe(utterance: Utterance, o: SttOptions): ProviderResult<Transcript> =
            ProviderResult.Ok(Transcript(text, utterance.final))
    }

    private class Llm(val answer: List<String>) : LlmProvider {
        override fun chat(request: ChatRequest): Flow<ChatDelta> = flow { answer.forEach { emit(ChatDelta.Text(it)) } }
    }

    /** A remote backend that asks before it acts. */
    private class Asking(val answer: CompletableDeferred<Boolean>) : AssistantBackend {
        override fun session(trigger: AiTrigger, mic: Flow<Pcm16k>, tools: DeviceTools) = ask("", tools)

        override fun ask(question: String, tools: DeviceTools): Flow<AssistantEvent> = flow {
            emit(AssistantEvent.Question("Delete my notes", final = true))
            emit(AssistantEvent.Confirm("Delete 2 notes", "notes_delete", answer))
            emit(AssistantEvent.Answer(if (answer.await()) "Deleted." else "Kept."))
            emit(AssistantEvent.Done())
        }
    }

    private suspend fun TestScope.running(
        schema: EvenAiSchema,
        stt: String = "What time is it?",
        settings: Map<String, SettingValue> = emptyMap(),
        backends: Map<BackendChoice, AssistantBackend> = emptyMap(),
    ): EvenAiRig {
        val r = connected(schema)
        val feature = EvenAiFeature(
            EvenAiDeps(
                history = MemoryHistoryStore(),
                audioIn = Mic(),
                services = { AssistantServices(Stt(stt), Llm(listOf("It is ", "eight."))) },
                backends = backends,
            ),
        )
        val config = FeatureConfigSource { MutableStateFlow(settings) }
        val host = FeatureHost(
            r.driver, FeatureRegistry(listOf(feature)), ProviderSet.Empty, config, clock = r.clock, timeSource = testScheduler.timeSource,
        )
        backgroundScope.launch { host.run() }
        withTimeout(STEP) { host.states.first { it[EvenAiFeature.ID] == FeatureState.Running } }
        delay(2.seconds) // the home push and the config
        return r
    }

    @Test
    fun aSpokenTurnOn241FirmwareIsShownSavedAndPaged() = runTest {
        val r = running(EvenAiSchema.V241)
        assertTrue(r.ai.view.value.home!!.greeting.startsWith("Good"))
        assertEquals(30, r.ai.view.value.config!!.autoExitS)
        r.ai.wake()
        delay(5.seconds)
        val v = r.ai.view.value
        assertEquals("What time is it?", v.question)
        assertEquals("It is eight.", v.answer)
        assertTrue(v.answerDone)
        assertEquals(emptyList(), v.problems)
        assertEquals("What time is it?", v.topics.values.single().title)

        r.ai.requestHistory(requestId = 1)
        delay(2.seconds)
        val page = r.ai.view.value.history.single()
        assertTrue(page.ended)
        assertEquals("What time is it?", (page.items.single() as SimHistoryItem.Topic).title)

        // Nothing more happens: the popup closes (the feature's idle timer or the firmware's auto exit, both 30 s).
        delay(35.seconds)
        assertEquals(PopupState.Closed, r.ai.view.value.state)
    }

    @Test
    fun aConfirmationIsAnsweredOnTheGlasses() = runTest {
        val answer = CompletableDeferred<Boolean>()
        val lapin = mapOf(BackendChoice.Lapin to Asking(answer))
        val r = running(EvenAiSchema.V241, settings = mapOf(EvenAiConfigs.BACKEND to SettingValue.Text("lapin")), backends = lapin)
        r.ai.wake()
        delay(2.seconds)
        val card = r.ai.view.value.card!!
        assertEquals("action" to "Delete 2 notes", card.kind to card.title)
        r.ai.confirmCard(card.options.first().first)
        delay(2.seconds)
        assertTrue(answer.isCompleted && answer.getCompleted())
        assertEquals("Deleted.", r.ai.view.value.answer)
    }

    @Test
    fun on232FirmwareAVoiceCommandAnswersInWords() = runTest {
        val r = running(EvenAiSchema.V232, stt = "brightness 60")
        assertEquals(null, r.ai.view.value.home)
        // 2.3.2 has no trigger info; the WAKE_UP is decoded as a plain wake-up.
        r.ai.wake()
        delay(5.seconds)
        assertEquals(60, r.glasses.view.value.settings.brightness)
        assertEquals("Brightness set to 60%.", r.ai.view.value.answer)
        assertEquals(null, r.ai.view.value.card)
        assertEquals(emptyList(), r.ai.view.value.problems)
    }
}
