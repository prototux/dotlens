package net.prototux.nothingeven.core.sim.evenai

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
import net.prototux.nothingeven.core.sim.has
import net.prototux.nothingeven.core.sim.int
import net.prototux.nothingeven.core.sim.message
import net.prototux.nothingeven.core.sim.messages
import net.prototux.nothingeven.core.sim.string
import net.prototux.nothingeven.core.sim.varint
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * SID 7, the native Even AI popup, decoded by hand from `even_ai.proto` 2.4.1 (I13: independent of the driver).
 * Modelled rules, with their sources:
 * - every command 1..10 (2.4.1: 1..12) is echoed with its msgId; others, and a magic equal to the previous one,
 *   get COMM_RSP 8 NOT_SUPPORT / 7 DUPLICATE (`PROTOCOL_NATIVE.md` §1.1, §0.2 [F]). That COMM_RSP echoes the
 *   msgId is the sim's assumption;
 * - ASK/REPLY/SKILL before ENTER, and REPLY/SKILL before an ASK, are not shown (§1.4, firmware strings);
 * - REPLY text over [ReplyLimits.MAX_BYTES] and REPLY packets closer than [ReplyLimits.MIN_GAP] are problems (v1);
 * - no ENTER within [WAKE_TIMEOUT] of a wake-up, or no heartbeat for [HEARTBEAT_DEADLINE], and the firmware exits
 *   itself (`even_ai_timer.c` [F]); after an answer it exits after `autoExitTimeoutS` (2.4.1, ours to model).
 */
internal class EvenAiService(private val fw: G2Firmware, private val env: SimEnv) {
    val view = MutableStateFlow(EvenAiView())
    var schema = EvenAiSchema.V241

    /** Sends an unsolicited `07-01` frame from the right lens; wired by [GlassesSim]. */
    var push: (ByteArray) -> Boolean = { false }

    private var lastMagic: Long? = null
    private var lastReplyAt: Duration? = null
    private var asked = false
    /** The wake answer or heartbeat deadline. */
    private var watchdog: Job? = null
    private var autoExit: Job? = null

    fun handle(req: Request): List<Reply> {
        val magic = req.msgId
        if (magic != null && magic == lastMagic) return listOf(commRsp(req, DUPLICATE_RESPONSE))
        lastMagic = magic
        val cmd = req.command ?: 0
        val top = if (schema == EvenAiSchema.V241) CMD_HISTORY else CMD_CONFIG
        if (cmd !in CMD_CTRL..top) return listOf(commRsp(req, NOT_SUPPORT))
        when (cmd) {
            CMD_CTRL -> ctrl(req.fields)
            CMD_ASK -> ask(req.fields)
            CMD_ANALYSE -> if (open()) update { it.copy(state = PopupState.Thinking) }
            CMD_REPLY -> reply(req.fields)
            CMD_SKILL -> skill(req.fields)
            CMD_PROMPT -> update { it.copy(prompt = req.fields.message(F_PROMPT)?.int(1) ?: 0) }
            CMD_HEARTBEAT -> heartbeat()
            CMD_CONFIG -> config(req.fields)
            CMD_HOME -> home(req.fields)
            CMD_HISTORY -> req.fields.message(F_HISTORY)?.let { history(it) }
            else -> fw.note(req.peer, "even_ai cmd $cmd not modelled")
        }
        return listOf(echo(req, cmd))
    }

    /** The wearer opened Even AI: CTRL WAKE_UP (2.4.1 with `triggerInfo.source`). */
    fun wake(source: Int): Boolean {
        val ctrl = PbWriter().varint(1, STATUS_WAKE_UP)
        if (schema == EvenAiSchema.V241) ctrl.msg(F_TRIGGER, PbWriter().varint(1, source))
        update { it.copy(state = PopupState.Woken) }
        arm(WAKE_TIMEOUT, "no ENTER after the wake-up")
        return notify(CMD_CTRL, F_CTRL, ctrl)
    }

    fun close(byFirmware: Boolean, why: String) {
        stopTimers()
        asked = false
        update { it.copy(state = PopupState.Closed, firmwareExits = it.firmwareExits + if (byFirmware) 1 else 0) }
        fw.note(null, "even_ai: popup closed ($why)")
        notify(CMD_CTRL, F_CTRL, PbWriter().varint(1, STATUS_EXIT))
    }

    fun linkLost() {
        stopTimers()
        asked = false
        lastMagic = null
        update { it.copy(state = PopupState.Closed) }
    }

    fun notify(cmd: Int, field: Int, body: PbWriter): Boolean {
        val frame = PbWriter().varint(1, cmd).varint(2, fw.nextDeviceMagic())
        if (schema == EvenAiSchema.V241 && view.value.sessionId != 0) frame.varint(F_SESSION, view.value.sessionId)
        return push(frame.msg(field, body).toByteArray())
    }

    private fun ctrl(f: List<PbField>) {
        when (f.message(F_CTRL)?.int(1) ?: 0) {
            STATUS_ENTER -> {
                asked = false
                lastReplyAt = null
                autoExit?.cancel()
                // A new session: what the last one showed is gone; config, home, history and counters stay.
                update {
                    it.copy(
                        state = PopupState.Open, sessionId = f.int(F_SESSION) ?: 0, question = "", answer = "", answerDone = false,
                        replyPackets = 0, largestReply = 0, shortestReplyGapMs = null, turnIds = emptyList(), prompt = null, card = null,
                    )
                }
                arm(HEARTBEAT_DEADLINE, "no heartbeat for $HEARTBEAT_DEADLINE")
            }
            STATUS_EXIT -> close(byFirmware = false, why = "the phone sent EXIT")
            else -> {}
        }
    }

    private fun ask(f: List<PbField>) {
        if (!open()) return problem("ASK before ENTER")
        val ask = f.message(F_ASK) ?: return
        autoExit?.cancel()
        val text = ask.string(4).orEmpty()
        if (text.encodeToByteArray().size > ReplyLimits.RX_BYTES) problem("ASK text over ${ReplyLimits.RX_BYTES} B")
        val from = if (schema == EvenAiSchema.V241) ask.int(6) ?: 0 else 0
        asked = true
        update { v ->
            val q = if (from > 0) v.question.take(from) + text else text
            v.copy(question = q, turnIds = v.turnIds + (ask.varint(7) ?: 0)).withState()
        }
    }

    private fun reply(f: List<PbField>) {
        if (!open()) return problem("REPLY before ENTER")
        if (!asked) return problem("not asked, not allow to show reply")
        val reply = f.message(F_REPLY) ?: return
        val text = reply.bytes(4) ?: ByteArray(0)
        val now = env.now()
        val gap = lastReplyAt?.let { (now - it).inWholeMilliseconds }
        lastReplyAt = now
        if (text.size > ReplyLimits.MAX_BYTES) problem("REPLY text of ${text.size} B, over ${ReplyLimits.MAX_BYTES}")
        if (gap != null && gap < ReplyLimits.MIN_GAP.inWholeMilliseconds) problem("REPLY packets ${gap} ms apart")
        val end = (reply.int(6) ?: 0) != 0
        update { v ->
            v.copy(
                state = PopupState.Open,
                answer = (if (v.answerDone) "" else v.answer) + text.decodeToString(),
                answerDone = end,
                replyPackets = v.replyPackets + 1,
                largestReply = maxOf(v.largestReply, text.size),
                shortestReplyGapMs = gap?.let { g -> v.shortestReplyGapMs?.let { minOf(it, g) } ?: g } ?: v.shortestReplyGapMs,
            )
        }
        if (end) answered()
    }

    private fun skill(f: List<PbField>) {
        if (!open()) return problem("SKILL before ENTER")
        if (!asked) return problem("not asked, not allow to show skills text")
        val s = f.message(F_SKILL) ?: return
        val card = SimCards.decode(s, schema == EvenAiSchema.V241)
        update { it.copy(card = card).withState() }
    }

    private fun heartbeat() {
        update { it.copy(heartbeats = it.heartbeats + 1) }
        if (open()) arm(HEARTBEAT_DEADLINE, "no heartbeat for $HEARTBEAT_DEADLINE")
    }

    private fun config(f: List<PbField>) {
        val c = f.message(F_CONFIG) ?: return
        update { it.copy(config = SimAiConfig((c.int(1) ?: 0) != 0, c.int(2) ?: 0, c.int(6) ?: 0)) }
    }

    private fun home(f: List<PbField>) {
        val h = f.message(F_HOME) ?: return
        val suggestions = h.messages(2).map { (it.int(1) ?: 0) to it.string(2).orEmpty() }
        update { it.copy(home = SimHome(h.string(1).orEmpty(), suggestions)) }
    }

    private fun history(h: List<PbField>) {
        when (h.int(1) ?: 0) {
            HISTORY_PAGE_ITEM -> h.message(3)?.let { item ->
                val requestId = item.int(1) ?: 0
                val entry = SimCards.historyItem(item) ?: return
                update { v -> v.copy(history = v.history.upsert(requestId) { it.copy(items = it.items + entry) }) }
            }
            HISTORY_PAGE_END -> h.message(4)?.let { end ->
                val requestId = end.int(1) ?: 0
                update { v ->
                    v.copy(
                        history = v.history.upsert(requestId) {
                            it.copy(ended = true, hasOlder = end.has(5) && end.int(5) != 0, hasNewer = end.has(6) && end.int(6) != 0,
                                failed = (end.int(3) ?: 0) != 0)
                        },
                    )
                }
            }
            HISTORY_TOPIC_UPSERT -> h.message(5)?.let { t ->
                val topic = SimCards.topic(t)
                update { it.copy(topics = it.topics + (topic.id to topic)) }
            }
            else -> {}
        }
    }

    private fun answered() {
        val seconds = view.value.config?.autoExitS ?: 0
        // The typewriter finishing (§1.4 step 8): STREAM_COMPLETE.
        notify(CMD_EVENT, F_EVENT, PbWriter().varint(1, EVENT_STREAM_COMPLETE))
        if (schema == EvenAiSchema.V241 && seconds > 0) {
            autoExit?.cancel()
            autoExit = later(seconds.seconds, "auto exit after $seconds s")
        }
    }

    /** The wake answer and the heartbeat deadline share one timer; each re-arm replaces it. */
    private fun arm(after: Duration, why: String) {
        watchdog?.cancel()
        watchdog = later(after, why)
    }

    private fun later(after: Duration, why: String): Job =
        env.after(after) { if (view.value.state != PopupState.Closed) close(byFirmware = true, why = why) }

    private fun stopTimers() {
        watchdog?.cancel()
        autoExit?.cancel()
    }

    private fun open(): Boolean = view.value.state == PopupState.Open || view.value.state == PopupState.Thinking

    private fun EvenAiView.withState(): EvenAiView = if (state == PopupState.Thinking) copy(state = PopupState.Open) else this

    private fun problem(p: String) {
        fw.note(null, "even_ai: $p")
        update { it.copy(problems = it.problems + p) }
    }

    private fun update(change: (EvenAiView) -> EvenAiView) = view.update(change)

    private fun echo(req: Request, cmd: Int): Reply {
        val body = PbWriter().varint(1, cmd)
        req.msgId?.let { body.varint(2, it) }
        return Reply(G2Svc.reply(SID), body.toByteArray(), fw.timings.nativeAck)
    }

    private fun commRsp(req: Request, code: Int): Reply {
        val body = PbWriter().varint(1, CMD_COMM_RSP)
        req.msgId?.let { body.varint(2, it) }
        return Reply(G2Svc.reply(SID), body.msg(F_RESP, PbWriter().varint(1, code)).toByteArray(), fw.timings.nativeAck)
    }

    private fun List<SimHistoryPage>.upsert(requestId: Int, change: (SimHistoryPage) -> SimHistoryPage): List<SimHistoryPage> {
        val i = indexOfFirst { it.requestId == requestId && !it.ended }
        return if (i < 0) this + change(SimHistoryPage(requestId, emptyList())) else toMutableList().also { it[i] = change(it[i]) }
    }

    companion object {
        const val SID = 0x07

        /** `even_ai_timer.c` [F]: the 3 s common timer after a wake-up (§1.4 step 2). */
        val WAKE_TIMEOUT: Duration = 3.seconds

        /** `even_ai_timer.c` [F]: 10 000 ticks, about 10 s (§1.4 step 9). */
        val HEARTBEAT_DEADLINE: Duration = 10.seconds

        const val CMD_CTRL = 1
        const val CMD_VAD = 2
        const val CMD_ASK = 3
        const val CMD_ANALYSE = 4
        const val CMD_REPLY = 5
        const val CMD_SKILL = 6
        const val CMD_PROMPT = 7
        const val CMD_EVENT = 8
        const val CMD_HEARTBEAT = 9
        const val CMD_CONFIG = 10
        const val CMD_HOME = 11
        const val CMD_HISTORY = 12
        const val CMD_COMM_RSP = 161

        const val F_CTRL = 3
        const val F_VAD = 4
        const val F_ASK = 5
        const val F_REPLY = 7
        const val F_SKILL = 8
        const val F_PROMPT = 9
        const val F_EVENT = 10
        const val F_RESP = 12
        const val F_CONFIG = 13
        const val F_SESSION = 14
        const val F_HOME = 15
        const val F_HISTORY = 16
        const val F_TRIGGER = 3

        const val STATUS_WAKE_UP = 1
        const val STATUS_ENTER = 2
        const val STATUS_EXIT = 3

        const val EVENT_SCROLL = 1
        const val EVENT_STREAM_COMPLETE = 2
        const val EVENT_SKILL_CONFIRM = 6
        const val EVENT_SKILL_TIMEOUT = 7
        const val EVENT_SKILL_CANCEL = 8
        const val EVENT_SUGGESTION_CONFIRM = 9
        const val EVENT_HOME_REQUEST = 10

        const val HISTORY_PAGE_REQUEST = 1
        const val HISTORY_PAGE_ITEM = 2
        const val HISTORY_PAGE_END = 3
        const val HISTORY_TOPIC_UPSERT = 4
        const val HISTORY_DELETE_RECORD = 5
        const val HISTORY_DELETE_TOPIC = 6

        /** `eErrorCode` (common.proto). */
        const val DUPLICATE_RESPONSE = 7
        const val NOT_SUPPORT = 8
    }
}

/** The REPLY limits the sim checks (evenapp v1 `even_ai.py`; RX struct `PROTOCOL_NATIVE.md` §1.2). */
object ReplyLimits {
    const val MAX_BYTES = 512
    const val RX_BYTES = 520
    val MIN_GAP: Duration = 150.milliseconds
}
