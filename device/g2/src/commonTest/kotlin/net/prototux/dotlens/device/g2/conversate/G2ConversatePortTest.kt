package net.prototux.nothingeven.device.g2.conversate

import g2.conversate.ConversateCommResp
import g2.conversate.ConversateCommandId
import g2.conversate.ConversateCtrlCmd
import g2.conversate.ConversateDataPackage
import g2.conversate.ConversateInterfaceSwitchRequest
import g2.conversate.ConversatePrepNoteSelect
import g2.conversate.ConversateStatusNotify
import g2.conversate.ConversateTagTrackingData
import g2.conversate.ConversateTagType
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.conversate.ConversateLanguage
import net.prototux.nothingeven.core.device.conversate.ConversateRequest
import net.prototux.nothingeven.core.device.conversate.ConversateSetup
import net.prototux.nothingeven.core.device.conversate.CueCard
import net.prototux.nothingeven.core.device.conversate.CueKind
import net.prototux.nothingeven.core.device.conversate.PrepNote
import net.prototux.nothingeven.core.device.conversate.PrepNoteItem
import net.prototux.nothingeven.device.g2.FakeTransport
import net.prototux.nothingeven.device.g2.protocol.PbWriter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class G2ConversatePortTest {
    private fun FakeTransport.packages() = sent.map { ConversateDataPackage.ADAPTER.decode(it.payload) }

    private val setup = ConversateSetup(cueDuration = 8.seconds, languages = listOf(ConversateLanguage("en", "English")), language = "en")

    @Test
    fun startSendsTheSettingsThenTheNoteInPacketsAndHeartbeatsFollow() = runTest {
        val t = FakeTransport()
        val p = G2ConversatePort(t, 1.seconds, sleep = { delay(it) })
        val note = "Agenda. " + "x".repeat(900)
        assertEquals(PortResult.Ok, p.start(setup, PrepNote("Vendor call", note)))
        val pk = t.packages()
        val ctrl = pk.first().ctrl!!
        assertEquals(ConversateCtrlCmd.START, ctrl.cmd)
        assertEquals(listOf(1, 1, 1, 1, 8), ctrl.settings!!.let { listOf(it.aiCue, it.transcribe, it.autoPopEn, it.useAudio, it.cueDuration) })
        assertEquals("Vendor call", ctrl.noteInfo!!.title.utf8())
        assertEquals(pk.size - 1, ctrl.noteInfo!!.totalPackets)
        assertTrue(ctrl.langList.isEmpty(), "2.3.2 shape until the glasses speak 2.4.1")
        val packets = pk.drop(1).map { it.prepNotePacket!! }
        assertEquals(note, packets.joinToString("") { it.text.utf8() })
        assertEquals(packets.indices.toList(), packets.map { it.packetIndex })
        assertTrue(packets.all { it.text.size <= ConversateMessages.NOTE_PACKET_BYTES })

        val job = launch { p.run() }
        delay(G2ConversatePort.HEARTBEAT_INTERVAL * 2 + 10.milliseconds)
        assertEquals(2, t.packages().count { it.commandId == ConversateCommandId.CONVERSATE_HEART_BEAT })
        p.close()
        delay(G2ConversatePort.HEARTBEAT_INTERVAL * 2)
        assertEquals(2, t.packages().count { it.commandId == ConversateCommandId.CONVERSATE_HEART_BEAT }, "no heartbeat once closed")
        job.cancel()
    }

    @Test
    fun cueNumbersFollowTheSchemaTheGlassesSpeak() = runTest {
        val t = FakeTransport()
        val p = G2ConversatePort(t, 1.seconds, sleep = { delay(it) })
        val job = launch { p.run() }
        p.cue(CueCard(1, CueKind.Question, "Who", "Marek"))
        assertEquals(2, t.packages().last().tagData!!.tagType.value, "2.3.2 QUESTION")
        // An end-session request is 2.4.1-only: from then on the 2.4.1 numbers and fields.
        p.onInbound(Lens.Right, notify = true, ConversateDataPackage(commandId = ConversateCommandId.CONVERSATE_OS_REQUEST_END_SESSION))
        runCurrent()
        p.cue(CueCard(2, CueKind.Question, "Who", "Marek"))
        val tag = t.packages().last().tagData!!
        assertEquals(ConversateTagType.TAG_TYPE_QUESTION, tag.tagType)
        assertEquals(2, tag.tagId)
        assertEquals("Who" to "Marek", tag.tagText.utf8() to tag.tagTextExtend.utf8())
        p.prepNotes(listOf(PrepNoteItem(1, "Vendor call")), setup)
        val menu = t.packages().last().prepNoteList!!.menuConfig!!
        assertEquals(listOf("en" to "English"), menu.langList.map { it.key.utf8() to it.text.utf8() })
        job.cancel()
    }

    @Test
    fun glassesNotifiesBecomeRequestsAndOnlyTheRightLensCounts() = runTest {
        val p = G2ConversatePort(FakeTransport(), 1.seconds, sleep = { delay(it) })
        val job = launch { p.run() }
        val got = async { p.requests.take(6).toList() }
        runCurrent()
        fun pkg(id: ConversateCommandId, build: ConversateDataPackage.() -> ConversateDataPackage = { this }) =
            ConversateDataPackage(commandId = id).build()
        p.onInbound(Lens.Left, notify = true, pkg(ConversateCommandId.CONVERSATE_PREP_NOTE_LIST_REQUEST))
        p.onInbound(Lens.Right, notify = true, pkg(ConversateCommandId.CONVERSATE_PREP_NOTE_LIST_REQUEST))
        p.onInbound(Lens.Right, notify = true, pkg(ConversateCommandId.CONVERSATE_PREP_NOTE_SELECT) { copy(prepNoteSelect = ConversatePrepNoteSelect(selectId = 2)) })
        p.onInbound(Lens.Right, notify = true, pkg(ConversateCommandId.CONVERSATE_PREP_NOTE_SELECT) { copy(prepNoteSelect = ConversatePrepNoteSelect(isSkip = 1)) })
        p.onInbound(Lens.Right, notify = true, pkg(ConversateCommandId.CONVERSATE_TAG_TRACKING_DATA) {
            copy(tagTrackingData = ConversateTagTrackingData(tagId = 3, openType = 1, closeType = 2, durationTimeMs = 4200))
        })
        p.onInbound(Lens.Right, notify = true, pkg(ConversateCommandId.CONVERSATE_OS_REQUEST_INTERFACE_SWITCH) {
            copy(interfaceSwitchReq = ConversateInterfaceSwitchRequest(transcribe = 1, aiCue = 0))
        })
        p.onInbound(Lens.Right, notify = true, pkg(ConversateCommandId.CONVERSATE_STATUS_NOTIFY) {
            copy(statusNotify = ConversateStatusNotify(cmd = ConversateCtrlCmd.CLOSE))
        })
        runCurrent()
        assertEquals(
            listOf(
                ConversateRequest.PrepNotesWanted,
                ConversateRequest.NoteSelected(2),
                ConversateRequest.NoteSkipped,
                ConversateRequest.CueViewed(3, 4200.milliseconds, 1, 2),
                ConversateRequest.SwitchInterface(captions = true, cues = false),
                ConversateRequest.Closed,
            ),
            got.await(),
        )
        job.cancel()
    }

    @Test
    fun aCommRespWithAnErrorIsARefusalEvenWithACodeTheEnumLacks() = runTest {
        // COMM_RESP 13 DUPLICATE_PACKET (PROTOCOL_NATIVE.md §0.2): not in ConversateErrorCode.
        val t = FakeTransport {
            val body = PbWriter().varint(1, ConversateCommandId.CONVERSATE_COMM_RESP.value).varint(2, it.msgId)
            FakeTransport.reply(G2ConversatePort.SID, body.message(10, PbWriter().varint(1, 13)).encode())
        }
        val r = G2ConversatePort(t, 1.seconds, sleep = { delay(it) }).caption("hello", final = true)
        assertEquals(PortResult.Rejected(ConversateInbound.UNKNOWN_CODE, "conversate: error -1"), r)
        assertNull(ConversateInbound.refusal(ConversateCommResp()))
    }

    @Test
    fun aLongCaptionKeepsItsNewestWords() {
        val text = (1..200).joinToString(" ") { "word$it" }
        val tail = ConversateMessages.tail(text, ConversateMessages.CAPTION_BYTES)
        assertTrue(tail.encodeToByteArray().size <= ConversateMessages.CAPTION_BYTES)
        assertTrue(tail.endsWith("word200") && tail.startsWith("word"))
        val decoded = ConversateDataPackage.ADAPTER.decode(ConversateMessages.caption(4, text, final = false)).transcribeData!!
        assertEquals(tail to 0, decoded.transcribeText.utf8() to decoded.transcribeEndFlag)
        assertIs<String>(ConversateMessages.tail("ünïcödé", 4))
    }
}
