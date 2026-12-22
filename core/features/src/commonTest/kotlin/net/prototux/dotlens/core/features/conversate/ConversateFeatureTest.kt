package net.prototux.dotlens.core.features.conversate

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.dotlens.core.device.Port
import net.prototux.dotlens.core.device.PortKey
import net.prototux.dotlens.core.device.audio.AudioIn
import net.prototux.dotlens.core.device.conversate.ConversatePort
import net.prototux.dotlens.core.device.conversate.ConversateRequest
import net.prototux.dotlens.core.device.conversate.CueKind
import net.prototux.dotlens.core.device.conversate.PrepNoteItem
import net.prototux.dotlens.core.features.Harness
import net.prototux.dotlens.core.providers.llm.ChatRequest
import net.prototux.dotlens.core.providers.settings.SettingValue

/** The feature end to end on a fake glasses port: picker, captions, cues, dwell, the end and what is kept. */
@OptIn(ExperimentalCoroutinesApi::class)
class ConversateFeatureTest {
    private val said = listOf(
        "so which one of you is going to present the Q3 plan?",
        "I think Marek volunteered last time and he knows the numbers",
    )
    private val note = PrepNoteDoc(42, "Vendor call", "Ask who presents the Q3 plan.")
    private val snippet = KbSnippet(5, "Q3 plan §1", "Marek owns the Q3 numbers")

    private fun llm() = FakeLlm { r: ChatRequest ->
        val system = r.messages.first().content.orEmpty()
        when {
            system.startsWith(Prompts.CUE.getValue(CueKind.Question)) -> """{"title": "Presenter", "text": "Marek presents it.", "sources": [1]}"""
            system.startsWith(Prompts.CUE.getValue(CueKind.Suggest)) -> "{}"
            system == Prompts.CLOSING -> "Marek presents the Q3 plan."
            system == Prompts.SUMMARY -> "They agreed Marek presents."
            system == Prompts.INSIGHTS ->
                """{"topics": ["Q3 plan"], "questions": ["who presents?"], "action_items": [{"text": "Send Marek the deck", "owner": "me"}]}"""
            else -> "{}"
        }
    }

    private class Rig(val h: Harness, val port: FakeConversatePort, val feature: ConversateFeature, val llm: FakeLlm)

    private fun TestScope.rig(
        knowledge: FakeKnowledge,
        store: FakeStore,
        mic: Boolean = true,
        phoneMic: AudioIn? = null,
        sink: QuickListSink? = null,
    ): Rig {
        val port = FakeConversatePort()
        val llm = llm()
        val deps = ConversateDeps(
            services = { ConversateServices(stt = ScriptedStt(said), llm = llm) },
            phoneMic = phoneMic ?: if (mic) ScriptedMic(said.size, 2.seconds) { delay(it) } else null,
            store = store,
            knowledge = knowledge,
            quickList = sink,
        )
        val feature = ConversateFeature(deps)
        val h = Harness(this, mapOf<PortKey<*>, Port>(ConversatePort to port), feature)
        h.config[ConversateFeature.ID] = mapOf(
            ConversateConfigs.MIN_INTERVAL_S to SettingValue.Real(0.0),
            ConversateConfigs.REFRACTORY_S to SettingValue.Real(0.0),
            ConversateConfigs.SUMMARY_EVERY_S to SettingValue.Integer(0),
        )
        h.start()
        h.ready()
        return Rig(h, port, feature, llm)
    }

    @Test
    fun aSessionFromTheGlassesMenuShowsCaptionsAndACueAndKeepsWhatWasSaid() = runTest {
        val knowledge = FakeKnowledge(listOf(note), listOf(snippet))
        val store = FakeStore()
        val added = mutableListOf<ActionItem>()
        val r = rig(knowledge, store) { items, _ -> added += items; SinkResult.Added(items.size) }

        r.port.requests.emit(ConversateRequest.PrepNotesWanted)
        runCurrent()
        assertEquals(listOf(listOf(PrepNoteItem(1, "Vendor call"))), r.port.noteLists)

        r.port.requests.emit(ConversateRequest.NoteSelected(1))
        runCurrent()
        assertEquals("Ask who presents the Q3 plan.", r.port.starts.single().second?.text)
        assertEquals(listOf("Vendor call"), store.starts)

        advanceTimeBy(8.seconds)
        runCurrent()
        assertEquals(said.map { it to true }, r.port.captions.filter { it.second })
        val cue = r.port.cues.first()
        assertEquals(CueKind.Question, cue.kind)
        assertEquals("Presenter", cue.title)
        assertEquals(listOf(snippet), store.cues.first().citations)
        assertTrue(knowledge.searches.first().startsWith(said[0]))

        r.port.requests.emit(ConversateRequest.CueViewed(cue.id, 6.seconds, 1, 2))
        runCurrent()
        assertEquals(listOf(cue.id to 6.seconds), store.dwells)

        r.port.requests.emit(ConversateRequest.EndRequested)
        advanceTimeBy(10.seconds)
        runCurrent()
        val summaryCard = r.port.cues.last()
        assertEquals(CueKind.Summary to "Marek presents the Q3 plan.", summaryCard.kind to summaryCard.text)
        assertEquals(1, r.port.closes)
        assertEquals(2, store.finished.size, "the raw transcript first, then with the summary")
        val done = store.finished.last()
        assertEquals("They agreed Marek presents.", done.summary)
        assertTrue("[00:01] so which one of you" in done.transcript, done.transcript)
        assertTrue("Send Marek the deck" in done.insightsJson.orEmpty())
        assertEquals(listOf(ActionItem("Send Marek the deck", "me")), added)
        assertEquals("Vendor call", knowledge.remembered.single().first)
        val state = r.feature.state.value
        assertEquals(false, state.running)
        assertEquals(listOf("Q3 plan"), state.insights?.topics)
    }

    @Test
    fun aPauseClosesTheMicrophoneUntilTheWearerResumes() = runTest {
        val store = FakeStore()
        val talk = ScriptedMic(100, 2.seconds) { delay(it) }
        var open = 0
        var blocks = 0
        val mic = object : AudioIn {
            override val name = "counting mic"
            override fun capture() = talk.capture().onStart { open++ }.onEach { blocks++ }.onCompletion { open-- }
        }
        val r = rig(FakeKnowledge(), store, phoneMic = mic)
        r.port.requests.emit(ConversateRequest.NoteSkipped)
        // In the middle of the first sentence.
        advanceTimeBy(800.milliseconds)
        assertEquals(1, open)

        r.port.requests.emit(ConversateRequest.Paused)
        runCurrent()
        assertEquals(0, open, "the microphone is closed")
        val before = blocks
        advanceTimeBy(60.seconds)
        assertEquals(before, blocks, "nothing is recorded during the pause")
        assertTrue(r.port.captions.none { it.second }, "nothing is shown during the pause")

        r.port.requests.emit(ConversateRequest.Resumed)
        advanceTimeBy(2900.milliseconds)
        assertEquals(1, open)
        assertEquals(listOf(said[1]), r.port.captions.filter { it.second }.map { it.first })
        r.port.requests.emit(ConversateRequest.EndRequested)
        advanceTimeBy(10.seconds)
        val transcript = store.finished.last().transcript
        assertTrue(said.all { it in transcript }, "what was said before the pause is kept: $transcript")
    }

    @Test
    fun theGlassesClosingEndsTheSessionWithoutACloseOrClosingCard() = runTest {
        val store = FakeStore()
        val r = rig(FakeKnowledge(), store)
        r.port.requests.emit(ConversateRequest.NoteSkipped)
        runCurrent()
        assertEquals(null, r.port.starts.single().second)
        advanceTimeBy(3.seconds)
        r.port.requests.emit(ConversateRequest.Closed)
        advanceTimeBy(1.seconds)
        runCurrent()
        assertEquals(0, r.port.closes)
        assertTrue(r.port.cues.none { it.kind == CueKind.Summary })
        assertEquals(2, store.finished.size)
    }

    @Test
    fun aLinkLostWhileTheClosingCardIsWrittenKeepsTheTranscript() = runTest {
        val store = FakeStore()
        val r = rig(FakeKnowledge(listOf(note)), store)
        r.port.requests.emit(ConversateRequest.PrepNotesWanted)
        runCurrent()
        r.port.requests.emit(ConversateRequest.NoteSelected(1))
        advanceTimeBy(8.seconds)
        runCurrent()
        r.port.cueGate = CompletableDeferred()
        r.port.requests.emit(ConversateRequest.EndRequested)
        runCurrent()
        assertTrue(store.finished.isNotEmpty(), "saved before anything that can hang on the link")
        r.h.reconnect()
        val state = r.feature.state.value
        assertEquals(false, state.running)
        assertEquals("", state.partial)
    }

    @Test
    fun aPhoneStartWithoutAMicrophoneStillAnswersTheWearersSwitches() = runTest {
        val r = rig(FakeKnowledge(listOf(note)), FakeStore(), mic = false)
        r.port.requests.emit(ConversateRequest.SwitchInterface(captions = true, cues = false))
        runCurrent()
        assertEquals(Triple(true, false, false), r.port.switches.single(), "no session: refused")

        assertTrue(r.feature.start(noteDocId = 42))
        runCurrent()
        assertEquals("Vendor call", assertNotNull(r.port.starts.single().second).title)
        assertTrue(r.h.logs.any { "no microphone" in it }, r.h.logs.toString())
        r.port.requests.emit(ConversateRequest.SwitchInterface(captions = false, cues = true))
        runCurrent()
        assertEquals(Triple(false, true, true), r.port.switches.last())

        assertTrue(r.feature.stop())
        advanceTimeBy(500.milliseconds)
        runCurrent()
        assertEquals(1, r.port.closes)
        assertEquals(false, r.feature.state.value.running)
    }
}
