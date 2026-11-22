package net.prototux.nothingeven.core.sim.conversate

import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import net.prototux.nothingeven.core.sim.G2Firmware
import net.prototux.nothingeven.core.sim.G2Svc
import net.prototux.nothingeven.core.sim.PbField
import net.prototux.nothingeven.core.sim.PbWriter
import net.prototux.nothingeven.core.sim.Reply
import net.prototux.nothingeven.core.sim.Request
import net.prototux.nothingeven.core.sim.SimEnv
import net.prototux.nothingeven.core.sim.bytes
import net.prototux.nothingeven.core.sim.int
import net.prototux.nothingeven.core.sim.message
import net.prototux.nothingeven.core.sim.messages
import net.prototux.nothingeven.core.sim.string
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * SID 0x0B, the native Conversate screen, decoded by hand from `conversate.proto` 2.4.1 (I13: independent of the
 * driver). Modelled rules, with their sources:
 * - accepted commands are echoed `{f1 cmd, f2 msgId}` on `0B-00` (the sim's assumption, as for the other native
 *   services); a magic repeated within [DUPLICATE_WINDOW] gets COMM_RESP 13 DUPLICATE_PACKET
 *   (`PROTOCOL_NATIVE.md` §0.2 [F] `pb_service_conversate.c:215`); a command the phone may not send gets COMM_RESP 1;
 * - captions and cards outside a running session, captions with transcribe off and cards with aiCue off are
 *   problems, as are texts over v1's caps (the firmware's own limits are unverified);
 * - a card stays up `cueDuration` seconds, then closes and the glasses push TAG_TRACKING_DATA; a new card or the
 *   wearer closes it earlier. With auto-pop off it waits until the wearer opens it. The open/close type values
 *   ([OPEN_AUTO], [CLOSE_TIMEOUT], ...) are the sim's own: their meaning is undocumented;
 * - no phone traffic for [IDLE_CLOSE] and the firmware closes the session with STATUS_NOTIFY CLOSE
 *   (`PROTOCOL_NATIVE.md` §5: "auto-close after about 60 s idle", VERIFIED; that heartbeats count as traffic is
 *   the sim's assumption).
 */
internal class ConversateService(private val fw: G2Firmware, private val env: SimEnv) {
    val view = MutableStateFlow(ConversateView())

    /** Sends an unsolicited `0B-01` frame from the right lens; wired by `GlassesSim`. */
    var push: (ByteArray) -> Boolean = { false }

    private val magicSeen = mutableMapOf<Long, Duration>()
    private var cueTimer: Job? = null
    private var idle: Job? = null
    private val openTypes = mutableMapOf<Int, Int>()

    fun handle(req: Request): List<Reply> {
        val magic = req.msgId
        val now = env.now()
        if (magic != null) {
            val seen = magicSeen[magic]
            magicSeen[magic] = now
            if (seen != null && now - seen < DUPLICATE_WINDOW) return listOf(commRsp(req, DUPLICATE_PACKET))
        }
        val cmd = req.command ?: 0
        when (cmd) {
            CMD_CONTROL -> req.fields.message(F_CTRL)?.let { control(it) }
            CMD_NOTE_LIST -> req.fields.message(F_NOTE_LIST)?.let { noteList(it) }
            CMD_TAG -> req.fields.message(F_TAG)?.let { tag(it) }
            CMD_TRANSCRIBE -> req.fields.message(F_TRANSCRIBE)?.let { caption(it) }
            CMD_NOTE_PACKET -> req.fields.message(F_NOTE_PACKET)?.let { notePacket(it) }
            CMD_INTERFACE_RSP -> req.fields.message(F_INTERFACE_RSP)?.let { a ->
                update { it.copy(interfaceAnswers = it.interfaceAnswers + Triple(a.int(1) ?: 0, a.int(2) == 1, a.int(3) == 1)) }
            }
            CMD_LANG_RSP -> req.fields.message(F_LANG_RSP)?.let { a -> update { it.copy(languageAnswers = it.languageAnswers + (a.int(1) ?: 0)) } }
            CMD_HEARTBEAT -> update { it.copy(heartbeats = it.heartbeats + 1) }
            else -> return listOf(commRsp(req, ERR_FAIL)).also { problem("phone sent command $cmd") }
        }
        if (open()) armIdle()
        return listOf(echo(req, cmd))
    }

    // ----------------------------------------------------------------- the wearer (ConversateSim)

    fun wantNotes(): Boolean = notify(CMD_NOTE_LIST_REQ, F_NOTE_LIST_REQ, PbWriter())

    fun select(id: Int?): Boolean {
        val body = if (id == null) PbWriter().varint(1, 1) else PbWriter().varint(2, id)
        return notify(CMD_NOTE_SELECT, F_NOTE_SELECT, body)
    }

    fun switchInterface(captions: Boolean, cues: Boolean): Boolean =
        notify(CMD_INTERFACE_REQ, F_INTERFACE_REQ, PbWriter().varint(1, if (captions) 1 else 0).varint(2, if (cues) 1 else 0))

    fun switchLanguage(key: String): Boolean = notify(CMD_LANG_REQ, F_LANG_REQ, PbWriter().string(1, key))

    fun endSession(): Boolean = notify(CMD_END_REQ, F_END_REQ, PbWriter())

    /** The wearer opens a card that waits (auto-pop off). */
    fun openCue(): Boolean {
        val cue = view.value.cue?.takeIf { it.shownAtMs == null } ?: return false
        show(cue, OPEN_WEARER)
        return true
    }

    /** The wearer closes the card on screen. */
    fun dismissCue(): Boolean {
        val cue = view.value.cue?.takeIf { it.shownAtMs != null } ?: return false
        closeCue(cue, CLOSE_WEARER)
        return true
    }

    /** The wearer, or the firmware ([byFirmware]: its idle timeout), closes the session. */
    fun close(byFirmware: Boolean, why: String): Boolean {
        stopTimers()
        update { it.copy(screen = ConversateScreen.Closed, cue = null, caption = "", firmwareCloses = it.firmwareCloses + if (byFirmware) 1 else 0) }
        fw.note(null, "conversate: closed ($why)")
        return notify(CMD_STATUS, F_STATUS, PbWriter().varint(1, CTRL_CLOSE))
    }

    fun linkLost() {
        stopTimers()
        magicSeen.clear()
        update { it.copy(screen = ConversateScreen.Closed, cue = null, caption = "") }
    }

    // ----------------------------------------------------------------- phone commands

    private fun control(c: List<PbField>) {
        when (c.int(1) ?: 0) {
            CTRL_START -> start(c)
            CTRL_CLOSE -> {
                stopTimers()
                update { it.copy(screen = ConversateScreen.Closed, cue = null, caption = "") }
            }
            CTRL_PAUSE -> if (open()) update { it.copy(screen = ConversateScreen.Paused) }
            CTRL_RESUME -> if (view.value.screen == ConversateScreen.Paused) update { it.copy(screen = ConversateScreen.Running) }
            CTRL_CONFIG -> c.message(2)?.let { s -> update { it.copy(settings = readSettings(s)) } }
            else -> problem("CONTROL with cmd ${c.int(1)}")
        }
    }

    private fun start(c: List<PbField>) {
        val settings = c.message(2)?.let(::readSettings) ?: return problem("CONTROL START without settings")
        val note = c.message(3)
        val packets = note?.int(2) ?: 0
        update {
            it.copy(
                screen = if (packets > 0) ConversateScreen.Starting else ConversateScreen.Running,
                settings = settings, noteTitle = note?.string(1), noteText = "", notePackets = packets,
                caption = "", lines = emptyList(), cue = null,
            )
        }
    }

    private fun noteList(l: List<PbField>) {
        val notes = l.messages(1).map { (it.int(1) ?: 0) to it.string(2).orEmpty() }
        val menu = l.message(3)?.let { m ->
            SimConversateMenu(
                m.int(1) == 1, m.int(2) == 1,
                m.messages(3).map { it.string(1).orEmpty() to it.string(2).orEmpty() }, m.string(4).orEmpty(),
            )
        }
        if (notes.any { (id, _) -> id == 0 }) problem("prep note id 0 (the selection's \"none\")")
        update { it.copy(screen = if (open()) it.screen else ConversateScreen.Picker, notes = notes, menu = menu) }
    }

    private fun notePacket(p: List<PbField>) {
        val v = view.value
        if (v.screen != ConversateScreen.Starting) return problem("PREP_NOTE_PACKET without a START announcing it")
        val index = p.int(1) ?: 0
        if (index >= v.notePackets) problem("PREP_NOTE_PACKET $index of ${v.notePackets}")
        val text = p.string(2).orEmpty()
        if (text.encodeToByteArray().size > NOTE_PACKET_BYTES) problem("PREP_NOTE_PACKET of ${text.encodeToByteArray().size} B")
        val done = index + 1 >= v.notePackets
        update { it.copy(noteText = it.noteText + text, screen = if (done) ConversateScreen.Running else it.screen) }
    }

    private fun caption(t: List<PbField>) {
        val v = view.value
        if (v.screen != ConversateScreen.Running) return problem("TRANSCRIBE_DATA while ${v.screen}")
        if (v.settings?.transcribe != true) problem("TRANSCRIBE_DATA with transcribe off")
        val bytes = t.bytes(1) ?: ByteArray(0)
        if (bytes.size > TEXT_BYTES) problem("caption of ${bytes.size} B")
        val text = bytes.decodeToString()
        if ((t.int(2) ?: 0) != 0) {
            update { it.copy(caption = "", lines = it.lines + text) }
        } else {
            update { it.copy(caption = text) }
        }
    }

    private fun tag(t: List<PbField>) {
        val v = view.value
        if (v.screen != ConversateScreen.Running) return problem("TAG_DATA while ${v.screen}")
        if (v.settings?.aiCue != true) problem("TAG_DATA with aiCue off")
        val title = t.string(2).orEmpty()
        val text = t.string(3).orEmpty()
        if (title.encodeToByteArray().size > TITLE_BYTES) problem("tag title of ${title.encodeToByteArray().size} B")
        if (text.encodeToByteArray().size > TEXT_BYTES) problem("tag text of ${text.encodeToByteArray().size} B")
        v.cue?.takeIf { it.shownAtMs != null }?.let { closeCue(it, CLOSE_REPLACED) }
        val cue = SimCue(t.int(4) ?: 0, t.int(1) ?: 0, title, text)
        update { it.copy(cue = cue, cues = it.cues + cue) }
        if (v.settings?.autoPop != false) show(cue, OPEN_AUTO)
    }

    // ----------------------------------------------------------------- cards and timers

    private fun show(cue: SimCue, openType: Int) {
        val shown = cue.copy(shownAtMs = env.now().inWholeMilliseconds)
        update { it.copy(cue = shown) }
        val seconds = view.value.settings?.cueDurationS?.takeIf { it > 0 } ?: DEFAULT_CUE_S
        cueTimer?.cancel()
        cueTimer = env.after(seconds.seconds) { view.value.cue?.takeIf { it.tagId == cue.tagId }?.let { closeCue(it, CLOSE_TIMEOUT) } }
        openTypes[cue.tagId] = openType
    }

    private fun closeCue(cue: SimCue, closeType: Int) {
        cueTimer?.cancel()
        val shownFor = env.now().inWholeMilliseconds - (cue.shownAtMs ?: env.now().inWholeMilliseconds)
        val tracking = SimTracking(cue.tagId, openTypes.remove(cue.tagId) ?: OPEN_AUTO, closeType, shownFor)
        update { it.copy(cue = if (it.cue?.tagId == cue.tagId) null else it.cue, tracking = it.tracking + tracking) }
        val body = PbWriter().varint(1, tracking.tagId).varint(2, tracking.openType).varint(3, tracking.closeType)
            .varint(4, tracking.durationMs)
        notify(CMD_TAG_TRACKING, F_TAG_TRACKING, body)
    }

    private fun armIdle() {
        idle?.cancel()
        idle = env.after(IDLE_CLOSE) { if (open()) close(byFirmware = true, why = "no phone traffic for $IDLE_CLOSE") }
    }

    private fun stopTimers() {
        cueTimer?.cancel()
        idle?.cancel()
    }

    private fun open(): Boolean = view.value.screen.let { it == ConversateScreen.Running || it == ConversateScreen.Paused || it == ConversateScreen.Starting }

    private fun readSettings(s: List<PbField>) = SimConversateSettings(
        aiCue = s.int(1) == 1, transcribe = s.int(2) == 1, autoPop = s.int(3) == 1, useAudio = s.int(4) == 1, cueDurationS = s.int(5) ?: 0,
    )

    private fun notify(cmd: Int, field: Int, body: PbWriter): Boolean =
        push(PbWriter().varint(1, cmd).varint(2, fw.nextDeviceMagic()).msg(field, body).toByteArray())

    private fun problem(p: String) {
        fw.note(null, "conversate: $p")
        update { it.copy(problems = it.problems + p) }
    }

    private fun update(change: (ConversateView) -> ConversateView) = view.update(change)

    private fun echo(req: Request, cmd: Int): Reply {
        val body = PbWriter().varint(1, cmd)
        req.msgId?.let { body.varint(2, it) }
        return Reply(G2Svc.reply(SID), body.toByteArray(), fw.timings.nativeAck)
    }

    private fun commRsp(req: Request, code: Int): Reply {
        val body = PbWriter().varint(1, CMD_COMM_RESP)
        req.msgId?.let { body.varint(2, it) }
        return Reply(G2Svc.reply(SID), body.msg(F_COMM_RESP, PbWriter().varint(1, code)).toByteArray(), fw.timings.nativeAck)
    }

    companion object {
        const val SID = 0x0B

        const val CMD_CONTROL = 1
        const val CMD_NOTE_LIST_REQ = 2
        const val CMD_NOTE_LIST = 3
        const val CMD_NOTE_SELECT = 4
        const val CMD_TAG = 5
        const val CMD_TRANSCRIBE = 6
        const val CMD_NOTE_PACKET = 7
        const val CMD_STATUS = 161
        const val CMD_COMM_RESP = 162
        const val CMD_TAG_TRACKING = 163
        const val CMD_INTERFACE_REQ = 164
        const val CMD_INTERFACE_RSP = 165
        const val CMD_LANG_REQ = 166
        const val CMD_LANG_RSP = 167
        const val CMD_END_REQ = 168
        const val CMD_HEARTBEAT = 255

        // `ConversateDataPackage` fields.
        const val F_CTRL = 3
        const val F_NOTE_LIST_REQ = 4
        const val F_NOTE_LIST = 5
        const val F_NOTE_SELECT = 6
        const val F_TAG = 7
        const val F_TRANSCRIBE = 8
        const val F_STATUS = 9
        const val F_COMM_RESP = 10
        const val F_TAG_TRACKING = 12
        const val F_NOTE_PACKET = 13
        const val F_INTERFACE_REQ = 14
        const val F_INTERFACE_RSP = 15
        const val F_LANG_REQ = 16
        const val F_LANG_RSP = 17
        const val F_END_REQ = 18

        const val CTRL_START = 1
        const val CTRL_CLOSE = 2
        const val CTRL_PAUSE = 3
        const val CTRL_RESUME = 4
        const val CTRL_CONFIG = 5

        const val ERR_FAIL = 1
        const val DUPLICATE_PACKET = 13
        val DUPLICATE_WINDOW: Duration = 3000.milliseconds
        val IDLE_CLOSE: Duration = 60.seconds

        /** The sim's own tracking values (undocumented on the wire). */
        const val OPEN_AUTO = 1
        const val OPEN_WEARER = 2
        const val CLOSE_WEARER = 1
        const val CLOSE_TIMEOUT = 2
        const val CLOSE_REPLACED = 3

        /** v1's caps (`Native.kt`), unverified on hardware. */
        const val TITLE_BYTES = 120
        const val TEXT_BYTES = 480
        const val NOTE_PACKET_BYTES = 480
        const val DEFAULT_CUE_S = 10
    }
}
