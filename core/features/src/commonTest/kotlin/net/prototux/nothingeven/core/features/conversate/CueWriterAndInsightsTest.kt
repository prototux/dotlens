package net.prototux.nothingeven.core.features.conversate

import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.conversate.CueKind
import net.prototux.nothingeven.core.features.conversate.engine.CueRequest
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.conversate.SpeakerTurn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class CueWriterAndInsightsTest {
    private val request = CueRequest(
        CueKind.Knowledge, "we compared the CXL pooling numbers", "a number, date or abbreviation came up",
        listOf("CXL"), 3.seconds, "rules", "we compared the CXL pooling numbers",
    )
    private val snippets = listOf(KbSnippet(1, "Pricing notes §2", "CXL pooling costs 40% less"), KbSnippet(2, "Q3 plan §1", "rollout"))

    @Test
    fun theKindsPromptTriggerNoteAndNumberedNotesGoToTheModel() = runTest {
        val llm = FakeLlm { """Sure: {"title": "CXL pooling", "text": "Shared memory over CXL.", "sources": [1, 7]}""" }
        val r = CueWriter(llm).write(request, PrepNoteDoc(9, "Vendor call", "Ask about pricing."), snippets)
        val cue = assertIs<ProviderResult.Ok<CueText?>>(r).value!!
        assertEquals("CXL pooling", cue.title)
        assertEquals("Shared memory over CXL.", cue.text)
        assertEquals(listOf(snippets[0]), cue.citations, "an out-of-range source number is ignored")
        val chat = llm.requests.single()
        assertTrue(llm.system(chat).startsWith(Prompts.CUE.getValue(CueKind.Knowledge)))
        assertTrue(Prompts.CUE_SOURCES in llm.system(chat))
        val user = chat.messages[1].content!!
        assertTrue("Focus on: CXL" in user && "Vendor call" in user && "[1] Pricing notes §2: CXL pooling costs 40% less" in user, user)
        assertEquals(CueWriter.TEMPERATURE, chat.temperature)
    }

    @Test
    fun anEmptyObjectOrBrokenJsonIsNothingUseful() {
        assertNull(CueWriter.parse("{}", emptyList()))
        assertNull(CueWriter.parse("""{"title": "x", "text": null}""", emptyList()))
        assertNull(CueWriter.parse("""{"title": "x", "text": "unterminated}""", emptyList()))
        assertNull(CueWriter.parse("I cannot help with that.", emptyList()))
        assertEquals(CueWriter.TITLE_CHARS, CueWriter.parse("""{"title": "${"t".repeat(80)}", "text": "y"}""", emptyList())!!.title.length)
    }

    @Test
    fun insightsReadTopicsQuestionsAndActionItemsAndFallBackToTheTranscriptsQuestions() = runTest {
        val llm = FakeLlm {
            """{"topics": ["Q3 rollout", ""], "questions": [], "action_items": [{"text": "Send the deck", "owner": "Marek", "due": null}, "Book the room", 3]}"""
        }
        val r = InsightWriter(llm).insights("who presents?\nMarek will.", listOf("who presents?"))
        val i = assertIs<ProviderResult.Ok<SessionInsights>>(r).value
        assertEquals(listOf("Q3 rollout"), i.topics)
        assertEquals(listOf("who presents?"), i.questions)
        assertEquals(listOf(ActionItem("Send the deck", "Marek", null), ActionItem("Book the room")), i.actionItems)
        assertTrue("\"action_items\"" in i.toJson())
    }

    @Test
    fun insightsReadBackWhatTheSessionStored() {
        val i = SessionInsights(
            topics = listOf("Q3 rollout"),
            questions = listOf("who presents?"),
            actionItems = listOf(ActionItem("Send the deck", "Marek", null), ActionItem("Book the room")),
            talk = TalkRatio(mapOf("a" to 0.75, "b" to 0.25), wearer = null),
            summaries = listOf(MidSummary(90.seconds, "kick-off")),
        )
        assertEquals(i, SessionInsights.fromJson(i.toJson()))
        assertNull(SessionInsights.fromJson("not json"))
        assertNull(SessionInsights.fromJson("[1]"))
    }

    @Test
    fun talkRatioNeedsTurnsAndKnowsTheWearerOnlyWhenTold() {
        assertNull(TalkRatio.of(emptyList()))
        val anonymous = TalkRatio.of(listOf(SpeakerTurn("a", 0.seconds, 30.seconds), SpeakerTurn("b", 30.seconds, 40.seconds)))!!
        assertEquals(0.75, anonymous.shares.getValue("a"), 1e-9)
        assertNull(anonymous.wearer)
        val known = TalkRatio.of(listOf(SpeakerTurn("me", 0.seconds, 10.seconds, wearer = true), SpeakerTurn("b", 10.seconds, 40.seconds, wearer = false)))!!
        assertEquals(0.25, known.wearer!!, 1e-9)
    }
}
