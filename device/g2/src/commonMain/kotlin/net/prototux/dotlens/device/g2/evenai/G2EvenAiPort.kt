package net.prototux.nothingeven.device.g2.evenai

import g2.common.eErrorCode
import g2.even_ai.EvenAIDataPackage
import g2.even_ai.eEvenAICommandId
import g2.even_ai.eEvenAIStatus
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.prototux.nothingeven.core.device.AiPrompt
import net.prototux.nothingeven.core.device.EvenAiAbilities
import net.prototux.nothingeven.core.device.EvenAiConfig
import net.prototux.nothingeven.core.device.EvenAiPort
import net.prototux.nothingeven.core.device.EvenAiRequest
import net.prototux.nothingeven.core.device.HistoryItem
import net.prototux.nothingeven.core.device.HistoryPage
import net.prototux.nothingeven.core.device.HistoryQuery
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.SkillCard
import net.prototux.nothingeven.core.device.Suggestion
import net.prototux.nothingeven.core.device.TurnRef
import net.prototux.nothingeven.core.link.FramePurpose
import net.prototux.nothingeven.device.g2.protocol.Inbound
import net.prototux.nothingeven.device.g2.protocol.ServiceTable
import net.prototux.nothingeven.device.g2.transport.G2Reply
import net.prototux.nothingeven.device.g2.transport.G2Request
import net.prototux.nothingeven.device.g2.transport.G2Transport
import net.prototux.nothingeven.device.g2.transport.ReplyKey
import net.prototux.nothingeven.device.g2.transport.toPortResult
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * [EvenAiPort] on the G2's native Even AI popup (SID 7, `PROTOCOL_NATIVE.md` §1.4): ENTER answers the wake-up,
 * a heartbeat keeps the popup open, ASK shows the question, REPLY streams the answer in packets of at most
 * [ReplyChunks.MAX_BYTES] at least [ReplyChunks.INTERVAL] apart.
 *
 * 2.3.2 or 2.4.1 shapes: nothing maps firmware versions to the 2.4.1 schema, so the port starts with 2.3.2 shapes
 * and switches to 2.4.1 once the glasses send something only 2.4.1 sends (trigger info, session id, 2.4.1
 * events, history) or echo a HOME push; firmware that answers HOME with COMM_RSP NOT_SUPPORT (cmd > 10,
 * §1.1 [F]) stays 2.3.2. [abilities] says which. [run] must run while the driver runs (inbound and heartbeat).
 */
class G2EvenAiPort(
    private val transport: G2Transport,
    private val timeout: Duration,
    /** Monotonic time for the REPLY pacing. */
    private val now: () -> Instant,
    private val sleep: suspend (Duration) -> Unit,
    private val log: (String) -> Unit = {},
    /** 2.4.1: send question edits as `replaceFrom` + the changed tail. Off sends the whole text every time. */
    private val askEdits: Boolean = true,
) : EvenAiPort {
    private val lock = Mutex()
    private val inbound = Channel<EvenAIDataPackage>(INBOUND_BUFFER)
    private val requestFlow = MutableSharedFlow<EvenAiRequest>(extraBufferCapacity = REQUEST_BUFFER)
    override val requests: Flow<EvenAiRequest> = requestFlow.asSharedFlow()

    private val abilitiesState = MutableStateFlow(EvenAiAbilities.Basic)
    override val abilities: StateFlow<EvenAiAbilities> = abilitiesState.asStateFlow()

    /** Null until the glasses showed which schema they speak. */
    @Volatile
    private var v241: Boolean? = null

    /** The popup is entered: heartbeats go out. */
    @Volatile
    private var isOpen = false

    /** A session id the glasses sent with their wake-up, taken by the next [open]. */
    @Volatile
    private var wokenSession = 0

    // Guarded by [lock].
    private var session = 0
    private var sessionCounter = 0
    private var asked = false
    private var shownAsk: Pair<TurnRef, String>? = null
    private var replyRef: TurnRef? = null
    private val pending = StringBuilder()
    private var lastReply: Instant? = null
    private var beats = 0

    /** Called by the inbound router for every Even AI frame; only the right lens's notifies count (§0.2). */
    fun onInbound(lens: Lens, notify: Boolean, p: EvenAIDataPackage) {
        if (!notify || lens != Lens.Right) return
        if (inbound.trySend(p).isFailure) log("even_ai: inbound queue full, frame dropped")
    }

    /** Turns glasses notifies into [requests] and sends the heartbeat while the popup is open. */
    suspend fun run(): Unit = coroutineScope {
        launch { heartbeats() }
        for (p in inbound) handle(p)
    }

    override suspend fun configure(config: EvenAiConfig): PortResult {
        // autoExitTimeoutS is a 2.4.1 field: left out (0) for 2.3.2 firmware.
        val autoExit = config.autoExit?.inWholeSeconds?.toInt()?.takeIf { v241 == true }
        return send(FramePurpose.Content) { EvenAiMessages.config(it, config.wakeWord, autoExit) }
    }

    override suspend fun open(): PortResult = lock.withLock {
        val id = wokenSession.takeIf { it != 0 } ?: nextSession()
        wokenSession = 0
        session = if (v241 == true) id else 0
        val r = send(FramePurpose.Content) { EvenAiMessages.ctrl(it, eEvenAIStatus.EVEN_AI_ENTER, session) }
        if (r == PortResult.Ok) {
            isOpen = true
            asked = false
            shownAsk = null
            replyRef = null
            pending.clear()
            beats = 0
        }
        r
    }

    override suspend fun thinking(): PortResult = lock.withLock {
        send(FramePurpose.Content) { EvenAiMessages.analyse(it, session) }
    }

    override suspend fun ask(ref: TurnRef, text: String): PortResult = lock.withLock {
        // The glasses only ever hold the cut text, so edits are computed against it (P4 review: replaceFrom used
        // to point past what had been sent once a question outgrew the limit).
        val shown = ReplyChunks.truncate(text)
        val previous = shownAsk?.takeIf { it.first == ref }?.second
        if (previous == shown) return@withLock PortResult.Ok
        val (from, tail) = if (v241 == true && askEdits && previous != null) edit(previous, shown) else 0 to shown
        // An empty ASK text is replaced with a space, as v1 did (`text or " "`).
        val wire = if (from == 0 && tail.isEmpty()) " " else tail
        val r = send(FramePurpose.Content) { EvenAiMessages.ask(it, wire, from, ids(ref)) }
        if (r == PortResult.Ok) {
            asked = true
            shownAsk = ref to shown
        }
        r
    }

    /**
     * Pieces arriving faster than [ReplyChunks.INTERVAL] are held and go out with the next call; [final] sends
     * everything held, waiting out the interval, with `fTextEnd` on the last packet.
     */
    override suspend fun reply(ref: TurnRef, chunk: String, final: Boolean): PortResult = lock.withLock {
        if (replyRef != ref) {
            if (pending.isNotEmpty()) log("even_ai: an unfinished answer was dropped")
            pending.clear()
            replyRef = ref
        }
        ensureAsked(ref)?.let { return@withLock it }
        pending.append(chunk)
        if (!final && (pending.isEmpty() || !intervalPassed())) return@withLock PortResult.Ok
        flush(ref, final)
    }

    override suspend fun skill(ref: TurnRef, card: SkillCard): PortResult = lock.withLock {
        val info = if (v241 == true) EvenAiCards.v241(card, ids(ref)) else EvenAiCards.legacy(card)
        if (info == null) return@withLock PortResult.Unsupported
        ensureAsked(ref)?.let { return@withLock it }
        send(FramePurpose.Content) { EvenAiMessages.skill(it, info, session) }
    }

    override suspend fun prompt(ref: TurnRef?, prompt: AiPrompt): PortResult = lock.withLock {
        val ids = ref?.let { ids(it) } ?: AiIds(session)
        send(FramePurpose.Content) { EvenAiMessages.prompt(it, prompt, ids) }
    }

    /** Also the schema probe: while the schema is unknown the push goes out and its answer decides. */
    override suspend fun home(greeting: String, suggestions: List<Suggestion>): PortResult = lock.withLock {
        if (v241 == false) return@withLock PortResult.Unsupported
        val reply = transport.send(request(FramePurpose.Content) { EvenAiMessages.home(it, greeting, suggestions) })
        when {
            isNotSupported(reply) -> PortResult.Unsupported.also { learn(false) }
            else -> result(reply).also { if (it == PortResult.Ok) learn(true) }
        }
    }

    override suspend fun history(query: HistoryQuery, page: HistoryPage): PortResult = lock.withLock {
        if (v241 != true) return@withLock PortResult.Unsupported
        for (h in EvenAiHistoryWire.page(query, page)) {
            val r = send(FramePurpose.Content) { EvenAiMessages.history(it, h, session) }
            if (r != PortResult.Ok) return@withLock r
        }
        PortResult.Ok
    }

    override suspend fun topic(topic: HistoryItem.Topic): PortResult = lock.withLock {
        if (v241 != true) return@withLock PortResult.Unsupported
        send(FramePurpose.Content) { EvenAiMessages.history(it, EvenAiHistoryWire.upsert(topic), session) }
    }

    override suspend fun exit(): PortResult = lock.withLock {
        isOpen = false
        send(FramePurpose.Content) { EvenAiMessages.ctrl(it, eEvenAIStatus.EVEN_AI_EXIT, session) }
    }

    private suspend fun handle(p: EvenAIDataPackage) {
        if (EvenAiInbound.isV241(p)) learn(true)
        p.ctrl?.let { ctrl ->
            when (ctrl.status) {
                eEvenAIStatus.EVEN_AI_WAKE_UP -> if (p.sessionId != 0) wokenSession = p.sessionId
                // The wearer or the firmware closed the popup (§1.4 step 10): no more heartbeats.
                eEvenAIStatus.EVEN_AI_EXIT -> isOpen = false
                else -> {}
            }
        }
        EvenAiInbound.request(p)?.let { requestFlow.emit(it) }
    }

    /** The firmware exits the popup after ~10 s without a heartbeat (§1.4 step 9); a lost link ends the popup. */
    private suspend fun heartbeats() {
        while (true) {
            sleep(HEARTBEAT_INTERVAL)
            if (!isOpen) continue
            val count = ++beats
            val r = send(FramePurpose.Heartbeat) { EvenAiMessages.heartbeat(it, count, session) }
            if (r == PortResult.NotConnected) isOpen = false
        }
    }

    /** "not asked, not allow to show reply/skills text" (§1.4): a placeholder ASK first. Null when asked. */
    private suspend fun ensureAsked(ref: TurnRef): PortResult? {
        if (asked) return null
        val r = send(FramePurpose.Content) { EvenAiMessages.ask(it, " ", 0, ids(ref)) }
        if (r != PortResult.Ok) return r
        asked = true
        // The verified ENTER, ASK " ", SKILL sequence is sent 400 ms apart (§1.4, [M] showNotificationsPanel).
        sleep(PLACEHOLDER_GAP)
        return null
    }

    private suspend fun flush(ref: TurnRef, end: Boolean): PortResult {
        val pieces = if (pending.isEmpty()) listOf("") else ReplyChunks.split(pending.toString())
        pending.clear()
        for ((i, piece) in pieces.withIndex()) {
            lastReply?.let { last -> (ReplyChunks.INTERVAL - (now() - last)).takeIf { it.isPositive() }?.let { sleep(it) } }
            val last = end && i == pieces.lastIndex
            val r = send(FramePurpose.Content) { EvenAiMessages.reply(it, piece, last, ids(ref)) }
            lastReply = now()
            if (r != PortResult.Ok) return r
        }
        if (end) replyRef = null
        return PortResult.Ok
    }

    private fun intervalPassed(): Boolean = lastReply?.let { now() - it >= ReplyChunks.INTERVAL } ?: true

    private fun ids(ref: TurnRef): AiIds = if (v241 == true) AiIds(session, ref.turn.value, ref.id) else AiIds.NONE

    private fun nextSession(): Int {
        sessionCounter = sessionCounter % MAX_SESSION + 1
        return sessionCounter
    }

    private fun learn(isV241: Boolean) {
        if (v241 == isV241) return
        v241 = isV241
        abilitiesState.value = if (isV241) EvenAiAbilities.Full else EvenAiAbilities.Basic
        log("even_ai: glasses speak the ${if (isV241) "2.4.1" else "2.3.2"} schema")
    }

    private suspend fun send(purpose: FramePurpose, build: (Int) -> ByteArray): PortResult =
        result(transport.send(request(purpose, build)))

    private fun request(purpose: FramePurpose, build: (Int) -> ByteArray) =
        G2Request(ServiceTable.EVEN_AI, reply = ReplyKey.MsgId, timeout = timeout, purpose = purpose, build = build)

    /** The glasses echo the command (§1.1); a COMM_RSP with an error code is a refusal. */
    private fun result(reply: G2Reply): PortResult {
        val code = commRspError(reply)
        if (code != null) return PortResult.Rejected(code.value, "even_ai: $code")
        return reply.toPortResult()
    }

    private fun isNotSupported(reply: G2Reply): Boolean = commRspError(reply) == eErrorCode.NOT_SUPPORT

    private fun commRspError(reply: G2Reply): eErrorCode? {
        val body = ((reply as? G2Reply.Replied)?.inbound as? Inbound.Decoded)?.body as? EvenAIDataPackage ?: return null
        if (body.commandId != eEvenAICommandId.COMM_RSP) return null
        return body.resp?.errorCode?.takeIf { it != eErrorCode.SUCCESS }
    }

    companion object {
        /** §1.4 step 9: "send one every 3-5 s"; the firmware's deadline is ~10 s. */
        val HEARTBEAT_INTERVAL: Duration = 3.seconds

        /** §1.4 skills: ENTER, ASK " " and SKILL went out 400 ms apart in the verified sequence. */
        val PLACEHOLDER_GAP: Duration = 400.milliseconds

        /** Ours: session ids stay one byte, like the magic (§0.2); the firmware's own range is unknown. */
        const val MAX_SESSION = 255

        private const val INBOUND_BUFFER = 64
        private const val REQUEST_BUFFER = 64

        /**
         * 2.4.1 `replaceFrom`, read as "keep the first n characters (UTF-16 units, as Dart strings count) and
         * append the text". Unverified on hardware; never splits a surrogate pair.
         */
        internal fun edit(previous: String, text: String): Pair<Int, String> {
            var n = previous.commonPrefixWith(text).length
            if (n > 0 && text[n - 1].isHighSurrogate()) n--
            return n to text.substring(n)
        }
    }
}
