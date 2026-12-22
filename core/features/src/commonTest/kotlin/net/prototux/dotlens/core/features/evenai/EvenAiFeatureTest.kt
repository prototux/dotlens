package net.prototux.dotlens.core.features.evenai

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.dotlens.core.device.AiPrompt
import net.prototux.dotlens.core.device.AiTrigger
import net.prototux.dotlens.core.device.EvenAiPort
import net.prototux.dotlens.core.device.EvenAiRequest
import net.prototux.dotlens.core.device.HistoryDirection
import net.prototux.dotlens.core.device.HistoryItem
import net.prototux.dotlens.core.device.HistoryQuery
import net.prototux.dotlens.core.device.Port
import net.prototux.dotlens.core.device.PortKey
import net.prototux.dotlens.core.device.SettingChange
import net.prototux.dotlens.core.device.SettingsPort
import net.prototux.dotlens.core.device.SkillCard
import net.prototux.dotlens.core.device.audio.AudioException
import net.prototux.dotlens.core.device.audio.PcmChunk
import net.prototux.dotlens.core.features.FakeSettings
import net.prototux.dotlens.core.features.Harness
import net.prototux.dotlens.core.features.evenai.backend.AssistantEvent
import net.prototux.dotlens.core.features.evenai.history.MemoryHistoryStore
import net.prototux.dotlens.core.features.evenai.tools.AppActions
import net.prototux.dotlens.core.providers.settings.SettingValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class EvenAiFeatureTest {
    private val port = FakeEvenAiPort()
    private val history = MemoryHistoryStore()
    private val stt = FakeStt()
    private val tts = FakeTts()
    private val speaker = FakeSpeaker()
    private var mic = FakeMic()
    private val tasks = FakeTasks()
    private val remote = FakeRemote()

    private fun TestScope.started(
        llm: FakeLlm = FakeLlm(FakeLlm.text("It is ", "eight.")),
        settings: Map<String, SettingValue> = emptyMap(),
        extraPorts: Map<PortKey<*>, Port> = emptyMap(),
    ): Pair<Harness, EvenAiFeature> {
        val deps = EvenAiDeps(
            history = history,
            audioIn = mic,
            audioOut = speaker,
            services = { AssistantServices(stt, llm, tts) },
            backends = mapOf(BackendChoice.Lapin to remote),
            apps = AppActions(tasks = tasks),
        )
        val feature = EvenAiFeature(deps)
        val h = Harness(this, mapOf<PortKey<*>, Port>(EvenAiPort to port) + extraPorts, feature)
        h.config[EvenAiFeature.ID] = settings
        h.start()
        h.ready()
        return h to feature
    }

    private suspend fun TestScope.wake(h: Harness, kind: AiTrigger.Kind = AiTrigger.Kind.LongPress) {
        h.driver.events.emit(AiTrigger(kind))
        runCurrent()
    }

    private suspend fun TestScope.request(r: EvenAiRequest) {
        port.requests.emit(r)
        runCurrent()
    }

    @Test
    fun aSpokenQuestionIsAnsweredOnTheGlassesSavedAndThePopupClosesWhenIdle() = runTest {
        val (h, _) = started()
        assertEquals(listOf("home Good morning []", "config wake=true exit=30s"), port.calls)
        wake(h)
        advanceTimeBy(5.seconds)
        // Session 1, turn 2: question record 4, answer record 5.
        assertEquals(
            listOf("open", "ask 4 What time is it?", "thinking", "reply 5 It is ", "reply 5 eight.", "reply 5  <end>", "topic What time is it?"),
            port.calls.drop(2),
        )
        val turn = history.turns(1).single()
        assertEquals("What time is it?" to "It is eight.", turn.question to turn.answer)
        assertEquals(1, mic.opened)

        advanceTimeBy(31.seconds)
        assertEquals("exit", port.calls.last())
    }

    @Test
    fun aFailingMicrophoneIsAnsweredOnTheGlassesOnce() = runTest {
        mic = FakeMic(failure = AudioException("no permission"))
        val (h, _) = started()
        wake(h)
        advanceTimeBy(5.seconds)
        assertEquals(1, mic.opened, "no retry loop")
        assertTrue(h.logs.none { "restarting" in it }, "${h.logs}")
        assertTrue(port.lines("reply").isNotEmpty(), "${port.calls}")
    }

    @Test
    fun theAnswerIsInTheHistoryBeforeItIsReadAloud() = runTest {
        speaker.gate = CompletableDeferred()
        val (h, _) = started(settings = mapOf(EvenAiConfigs.SPEAK_REPLIES to SettingValue.Flag(true)))
        wake(h)
        advanceTimeBy(5.seconds)
        assertEquals(1, tts.spoken.size)
        assertEquals("It is eight.", history.turns(1).single().answer, "while the speech still plays")
    }

    @Test
    fun theGlassesVoiceDetectionEndsListening() = runTest {
        // A wearer who never pauses: only the glasses' VAD (or the 15 s cap) ends the utterance.
        mic = FakeMic(quiet = 0, voiced = 10_000)
        val (h, _) = started()
        wake(h)
        advanceTimeBy(1.seconds)
        assertTrue(port.lines("ask").isEmpty())
        request(EvenAiRequest.SpeechEnded(timedOut = false))
        advanceTimeBy(1.seconds)
        assertEquals("ask 4 What time is it?", port.lines("ask").last())
    }

    @Test
    fun aLongPressReleaseIsPushToTalk() = runTest {
        mic = FakeMic(quiet = 0, voiced = 10_000)
        val (h, _) = started()
        wake(h)
        advanceTimeBy(2.seconds)
        wake(h, AiTrigger.Kind.LongLongPress)
        advanceTimeBy(1.seconds)
        assertEquals("ask 4 What time is it?", port.lines("ask").last())
    }

    @Test
    fun anUnreachableLapinServerFallsBackToThePipeline() = runTest {
        remote.unreachable = true
        val (h, _) = started(settings = mapOf(EvenAiConfigs.BACKEND to SettingValue.Text("lapin")))
        wake(h)
        advanceTimeBy(5.seconds)
        assertEquals(1, remote.sessions)
        assertTrue("reply 5 eight." in port.calls)
    }

    @Test
    fun withoutFallbackTheServerDownMessageIsShown() = runTest {
        remote.unreachable = true
        val settings = mapOf(EvenAiConfigs.BACKEND to SettingValue.Text("lapin"), EvenAiConfigs.FALLBACK to SettingValue.Text("fail"))
        val (h, _) = started(settings = settings)
        wake(h)
        advanceTimeBy(5.seconds)
        assertEquals(listOf("prompt ${AiPrompt.ServerError}", "reply 5 ${TurnRunner.SERVER_DOWN} <end>"), port.calls.takeLast(2))
        assertTrue(history.turns(1).isEmpty(), "nothing was asked, nothing is saved")
    }

    @Test
    fun aPickedSuggestionIsAskedAsATypedQuestion() = runTest {
        tasks.add("buy milk")
        val (_, _) = started(llm = FakeLlm(FakeLlm.text("Buy milk.")))
        assertEquals("home Good morning [What's on my QuickList?]", port.calls.first())
        request(EvenAiRequest.SuggestionConfirm(1))
        advanceTimeBy(1.seconds)
        assertTrue("ask 4 What's on my QuickList?" in port.calls)
        assertTrue("reply 5 Buy milk." in port.calls)
    }

    @Test
    fun historyPagesAndDeletesAreServedFromTheStore() = runTest {
        val (h, _) = started()
        wake(h)
        advanceTimeBy(5.seconds)
        request(EvenAiRequest.History(HistoryQuery(7, HistoryDirection.Latest, 0, 10)))
        val (query, page) = port.pages.single()
        assertEquals(7, query.requestId)
        assertEquals("What time is it?", (page.items.single() as HistoryItem.Topic).title)

        request(EvenAiRequest.DeleteRecord(4))
        assertTrue(history.turns(1).isEmpty())
    }

    @Test
    fun aConfirmationIsAYesNoCardAndTheWearersPickGoesBack() = runTest {
        val answer = CompletableDeferred<Boolean>()
        remote.script = listOf(
            AssistantEvent.Question("Clear my tasks", final = true),
            AssistantEvent.Confirm("Clear 3 tasks", "g2_tasks_clear", answer),
            AssistantEvent.Answer("Cleared."),
            AssistantEvent.Done(),
        )
        val (h, _) = started(settings = mapOf(EvenAiConfigs.BACKEND to SettingValue.Text("lapin")))
        wake(h)
        val card = assertIs<SkillCard.Choice>(port.cards.single())
        assertEquals("Clear 3 tasks", card.title)
        request(EvenAiRequest.SkillConfirm(card.instance, listOf(card.options.first().id)))
        assertEquals(true, answer.await())
        runCurrent()
        assertTrue("reply 5 Cleared." in port.calls)
    }

    @Test
    fun aConfirmationCardThatTimesOutIsNoAnswerNotANo() = runTest {
        val answer = CompletableDeferred<Boolean>()
        remote.script = listOf(
            AssistantEvent.Question("Clear my tasks", final = true),
            AssistantEvent.Confirm("Clear 3 tasks", "g2_tasks_clear", answer),
            AssistantEvent.Done(),
        )
        val (h, _) = started(settings = mapOf(EvenAiConfigs.BACKEND to SettingValue.Text("lapin")))
        wake(h)
        val card = assertIs<SkillCard.Choice>(port.cards.single())
        request(EvenAiRequest.SkillTimeout(card.instance))
        runCurrent()
        assertFalse(answer.isCompleted, "the backend's own timeout answers silence")
    }

    @Test
    fun theWearerClosingThePopupCancelsTheTurnAndTheNextWakeReopens() = runTest {
        remote.script = listOf(AssistantEvent.Confirm("Sure", "x", CompletableDeferred()))
        val (h, _) = started(settings = mapOf(EvenAiConfigs.BACKEND to SettingValue.Text("lapin")))
        wake(h)
        request(EvenAiRequest.Closed)
        assertEquals(1, speaker.stops)
        remote.script = emptyList()
        wake(h)
        assertEquals(2, port.calls.count { it == "open" })
    }

    @Test
    fun aTypedQuestionReportsItsProgress() = runTest {
        val (_, feature) = started(llm = FakeLlm(FakeLlm.text("Hi ", "there.")))
        val progress = feature.ask("Hello").toList()
        assertEquals(listOf(AskProgress.Reply("Hi "), AskProgress.Reply("there."), AskProgress.Done(null, onGlasses = true)), progress)
    }

    @Test
    fun aSpokenAnswerIsReadOutWhenAsked() = runTest {
        val (h, _) = started(settings = mapOf(EvenAiConfigs.SPEAK_REPLIES to SettingValue.Flag(true)))
        wake(h)
        advanceTimeBy(5.seconds)
        assertEquals(listOf("It is eight."), tts.spoken)
        assertEquals(1, speaker.played)
    }

    @Test
    fun lapinsOwnVoicePlaysWithoutSpeakReplies() = runTest {
        remote.script = listOf(
            AssistantEvent.Question("Hi", final = true),
            AssistantEvent.Answer("Hello."),
            AssistantEvent.Voice(flowOf(PcmChunk(ShortArray(160), 16_000))),
            AssistantEvent.Done(),
        )
        val (h, _) = started(settings = mapOf(EvenAiConfigs.BACKEND to SettingValue.Text("lapin")))
        wake(h)
        advanceTimeBy(5.seconds)
        assertEquals(1, speaker.played, "[lapin] play_replies alone is enough")
        assertTrue(tts.spoken.isEmpty())
    }

    @Test
    fun withoutCardsAVoiceCommandStillAnswersInWords() = runTest {
        port.abilities.value = port.abilities.value.copy(cards = false)
        stt.text = "brightness 60"
        val settings = FakeSettings()
        val (h, _) = started(extraPorts = mapOf(SettingsPort to settings))
        wake(h)
        advanceTimeBy(5.seconds)
        assertEquals(listOf<SettingChange>(SettingChange.Brightness(60, auto = false)), settings.applied)
        assertTrue("skill unsupported" in port.calls)
        assertTrue("reply 5 Brightness set to 60%." in port.calls)
    }
}
