package net.prototux.nothingeven.device.g2.evenai

import g2.even_ai.EvenAIDataPackage
import g2.even_ai.eEvenAIHistoryPacketType
import g2.even_ai.eEvenAISkill
import g2.even_ai.eEvenAISkillFeature
import g2.even_ai.eEvenAIStatus
import net.prototux.nothingeven.core.device.AiPrompt
import net.prototux.nothingeven.core.device.CardApp
import net.prototux.nothingeven.core.device.CardList
import net.prototux.nothingeven.core.device.CardOption
import net.prototux.nothingeven.core.device.CardValue
import net.prototux.nothingeven.core.device.HistoryDirection
import net.prototux.nothingeven.core.device.HistoryItem
import net.prototux.nothingeven.core.device.HistoryPage
import net.prototux.nothingeven.core.device.HistoryQuery
import net.prototux.nothingeven.core.device.SkillCard
import net.prototux.nothingeven.core.device.TodoEntry
import net.prototux.nothingeven.core.device.TurnId
import net.prototux.nothingeven.core.device.TurnRef
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant

/** Bytes against the example frames of `PROTOCOL_NATIVE.md` §1.6 (payload between header and CRC) and the 2.4.1 shapes. */
class EvenAiMessagesTest {
    private fun hex(s: String): ByteArray = s.split(' ').map { it.toInt(16).toByte() }.toByteArray()

    private fun decode(b: ByteArray) = EvenAIDataPackage.ADAPTER.decode(b)

    @Test
    fun theDocumentedFramesAreByteExact() {
        assertContentEquals(hex("08 01 10 40 1a 02 08 02"), EvenAiMessages.ctrl(0x40, eEvenAIStatus.EVEN_AI_ENTER, 0))
        assertContentEquals(hex("08 01 10 41 1a 02 08 03"), EvenAiMessages.ctrl(0x41, eEvenAIStatus.EVEN_AI_EXIT, 0))
        assertContentEquals(hex("08 04 10 43 32 00"), EvenAiMessages.analyse(0x43, 0))
        assertContentEquals(hex("08 09 10 46 5a 02 08 01"), EvenAiMessages.heartbeat(0x46, 1, 0))
        assertContentEquals(hex("08 07 10 48 4a 02 08 01"), EvenAiMessages.prompt(0x48, AiPrompt.NetworkError, AiIds.NONE))
        assertContentEquals(hex("08 0a 10 49 6a 04 08 01 10 20"), EvenAiMessages.config(0x49, wakeWord = true, autoExitS = null))
        // "Hey Even" off: voiceSwitch left out, as the official app sends it (§1.3).
        assertContentEquals(hex("08 0a 10 49 6a 02 10 20"), EvenAiMessages.config(0x49, wakeWord = false, autoExitS = null))
    }

    @Test
    fun askAndReplyCarryOnlyTextIn232Shape() {
        // The official app sends text only, no cmdCnt/streamEnable/textMode (v1 `ai_ask_text`, `ai_reply_text`).
        assertContentEquals(
            hex("08 03 10 42 2a 12 22 10") + "What time is it?".encodeToByteArray(),
            EvenAiMessages.ask(0x42, "What time is it?", 0, AiIds.NONE),
        )
        val last = decode(EvenAiMessages.reply(0x45, "3 pm.", end = true, ids = AiIds.NONE))
        assertEquals("3 pm.", last.replyInfo!!.text.utf8())
        assertEquals(1, last.replyInfo!!.fTextEnd)
        assertEquals(0, last.sessionId)
        assertEquals(0, decode(EvenAiMessages.reply(0x44, "It is ", end = false, ids = AiIds.NONE)).replyInfo!!.fTextEnd)
    }

    @Test
    fun the241ShapeCarriesSessionTurnAndRecordIds() {
        val ids = AiIds(session = 3, turn = 7, id = 15)
        val ask = decode(EvenAiMessages.ask(1, "rest", 4, ids))
        assertEquals(3, ask.sessionId)
        // Compared one by one: the three fields do not share a Kotlin type (int32 vs int64), and a list of mixed
        // Int and Long never equals one of the other mix.
        assertEquals(4L, ask.askInfo!!.replaceFrom.toLong())
        assertEquals(7L, ask.askInfo!!.turnId)
        assertEquals(15L, ask.askInfo!!.id)
        val prompt = decode(EvenAiMessages.prompt(2, AiPrompt.AiServerError, ids))
        assertEquals(7L, prompt.promptInfo!!.turnId)
    }

    @Test
    fun cardsMapToThe241SkillUis() {
        val ids = AiIds(1, 2, 5)
        val choice = EvenAiCards.v241(SkillCard.Choice(9, "Delete it?", "", listOf(CardOption(1, "Yes"), CardOption(2, "No"))), ids)
        assertEquals(9, choice.skillInstanceId)
        assertEquals(listOf("Yes", "No"), choice.actionUi!!.actions.map { it.text.utf8() })
        assertEquals(1, choice.actionUi!!.maxSelectionCount)
        assertNull(choice.text)

        val todos = EvenAiCards.v241(SkillCard.Items(1, "QuickList", CardList.Todos(listOf(TodoEntry("milk")))), ids)
        assertEquals(eEvenAISkill.QUICKLIST, todos.skillId)
        assertEquals("milk", todos.itemListUi!!.todoList!!.items.single().title.utf8())

        val value = EvenAiCards.v241(SkillCard.Value(1, "Brightness 60%", CardValue.Brightness(60)), ids)
        assertEquals(60, value.valueUi!!.brightnessPercent)
        assertEquals(eEvenAISkill.BRIGHTNESS, value.skillId)

        val launch = EvenAiCards.v241(SkillCard.Launch(1, CardApp.Navigate, "Navigating to the station"), ids)
        assertEquals(eEvenAISkillFeature.FEATURE_NAVIGATE, launch.featureUi!!.feature)
        // No feature value for QuickList: a plain skill with its text.
        assertEquals(eEvenAISkill.QUICKLIST, EvenAiCards.v241(SkillCard.Launch(1, CardApp.QuickList, "QuickList"), ids).skillId)
    }

    @Test
    fun only232SkillsThatOpenAnAppHaveA232Shape() {
        val open = assertNotNull(EvenAiCards.legacy(SkillCard.Launch(1, CardApp.Teleprompt, "Teleprompt")))
        // §1.4 VERIFIED shape for skill 3: {streamEnable 1, skillId, skillParam 1, text " ", fTextEnd 1}.
        assertEquals(listOf(1, eEvenAISkill.TELEPROMPT.value, 1, 1), listOf(open.streamEnable, open.skillId.value, open.skillParam, open.fTextEnd))
        assertEquals(" ", open.text!!.utf8())
        assertNull(EvenAiCards.legacy(SkillCard.Value(1, "x", CardValue.Brightness(1))))
        assertNull(EvenAiCards.legacy(SkillCard.Launch(1, CardApp.Terminal, "Terminal")))
    }

    @Test
    fun aHistoryPageIsItemsThenAnEnd() {
        val q = HistoryQuery(requestId = 4, direction = HistoryDirection.Older, anchor = 9, max = 10)
        val at = Instant.fromEpochSeconds(1_700_000_000)
        val ref = TurnRef(TurnId(3), 6)
        val page = HistoryPage(listOf(HistoryItem.Question(ref, at, "Hi"), HistoryItem.Answer(ref.copy(id = 7), at, "Hello")), hasOlder = true, hasNewer = false)
        val wire = EvenAiHistoryWire.page(q, page)
        assertEquals(
            listOf(eEvenAIHistoryPacketType.HISTORY_PAGE_ITEM, eEvenAIHistoryPacketType.HISTORY_PAGE_ITEM, eEvenAIHistoryPacketType.HISTORY_PAGE_END),
            wire.map { it.packetType },
        )
        assertEquals("Hi", wire[0].pageItem!!.record!!.ask!!.text.utf8())
        assertEquals(7L, wire[1].pageItem!!.record!!.reply!!.id)
        assertEquals(listOf(4, 2, 1), listOf(wire[2].pageEnd!!.requestId, wire[2].pageEnd!!.itemCount, if (wire[2].pageEnd!!.hasOlder) 1 else 0))
    }
}
