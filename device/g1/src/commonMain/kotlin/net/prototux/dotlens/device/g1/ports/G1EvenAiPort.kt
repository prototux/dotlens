package net.prototux.dotlens.device.g1.ports

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.dotlens.core.device.AiPrompt
import net.prototux.dotlens.core.device.EvenAiAbilities
import net.prototux.dotlens.core.device.EvenAiConfig
import net.prototux.dotlens.core.device.EvenAiPort
import net.prototux.dotlens.core.device.EvenAiRequest
import net.prototux.dotlens.core.device.HistoryItem
import net.prototux.dotlens.core.device.HistoryPage
import net.prototux.dotlens.core.device.HistoryQuery
import net.prototux.dotlens.core.device.Lens
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.SkillCard
import net.prototux.dotlens.core.device.Suggestion
import net.prototux.dotlens.core.device.TurnRef
import net.prototux.dotlens.device.g1.G1Frames
import net.prototux.dotlens.device.g1.G1Layout
import net.prototux.dotlens.device.g1.G1Op
import net.prototux.dotlens.device.g1.G1Screen
import net.prototux.dotlens.device.g1.G1Screens
import net.prototux.dotlens.device.g1.G1Text
import net.prototux.dotlens.device.g1.G1Transport

/**
 * The G1's own Even AI screen (commands 0x54 and 0x55, as the official app). The answer scrolls by itself, line by
 * line, until the wearer taps (right arm on, left arm back), and the screen closes some seconds after its end. The
 * screen shows no question, cards, home page or history.
 */
internal class G1EvenAiPort(private val transport: G1Transport, private val screens: G1Screens, private val log: (String) -> Unit) : EvenAiPort {
    /** One session; [id] tells a new one from the last. [top] is the first line on screen. */
    private data class View(
        val id: Int,
        /** The wearer is holding the touch bar. */
        val holding: Boolean = false,
        val text: String = "",
        val top: Int = 0,
        val final: Boolean = false,
        val manual: Boolean = false,
        val prompt: Pair<Int, String>? = null,
        val answering: TurnRef? = null,
        /** Counts taps, so one that moves nothing still keeps the answer up. */
        val taps: Int = 0,
    )

    private val view = MutableStateFlow<View?>(null)
    private val sessions = MutableStateFlow(0)
    private val exitAfter = MutableStateFlow(EXIT_AFTER)

    override val requests = MutableSharedFlow<EvenAiRequest>(extraBufferCapacity = 32, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val abilities: StateFlow<EvenAiAbilities> = MutableStateFlow(EvenAiAbilities.Basic)

    val active: Boolean get() = view.value != null

    /** The wearer holds the left touch bar: the glasses opened the screen and the right arm its microphone. */
    fun opened() {
        screens.opened(G1Screen.EvenAi)
        view.value = View(next(), holding = true)
    }

    fun released() {
        view.update { it?.copy(holding = false) }
        requests.tryEmit(EvenAiRequest.SpeechEnded(timedOut = false))
    }

    fun closed() {
        if (view.value == null) return
        view.value = null
        requests.tryEmit(EvenAiRequest.Closed)
    }

    fun tap(lens: Lens) {
        view.update { v ->
            v?.copy(manual = true, taps = v.taps + 1, top = (v.top + if (lens == Lens.Left) -G1Layout.LINES else G1Layout.LINES).coerceIn(0, lastTop(v)))
        }
        requests.tryEmit(EvenAiRequest.Activity)
    }

    /** The wake word is heard on the phone in the official app; this one has no engine for it. */
    override suspend fun configure(config: EvenAiConfig): PortResult {
        exitAfter.value = config.autoExit ?: EXIT_AFTER
        return if (config.wakeWord) PortResult.Unsupported else PortResult.Ok
    }

    override suspend fun open(): PortResult {
        if (view.value != null) return PortResult.Ok
        val r = screens.claim(G1Screen.EvenAi)
        if (r != PortResult.Ok) return r
        status(PREPARE)
        val opened = transport.both(G1Frames.framed(G1Op.AI, transport.seq(), STATUS, G1Frames.bytes(LISTEN, 0, 1)))
        if (opened == PortResult.Ok) view.value = View(next()) else screens.close(G1Screen.EvenAi)
        return opened
    }

    /** "Listening is over": the official app sends this same frame, without the question. */
    override suspend fun thinking(): PortResult =
        transport.both(G1Frames.framed(G1Op.AI, transport.seq(), HEARD, G1Frames.bytes(1, 0, 1, 0, 1, 0, 0)))

    override suspend fun ask(ref: TurnRef, text: String): PortResult = edit { it.copy(text = "", top = 0, final = false, prompt = null) }

    override suspend fun reply(ref: TurnRef, chunk: String, final: Boolean): PortResult = edit { v ->
        if (v.answering == ref) v.copy(text = v.text + chunk, final = final)
        else v.copy(text = chunk, top = 0, final = final, manual = false, prompt = null, answering = ref)
    }

    override suspend fun prompt(ref: TurnRef?, prompt: AiPrompt): PortResult =
        edit { it.copy(text = "", final = true, prompt = message(prompt), answering = null) }

    override suspend fun skill(ref: TurnRef, card: SkillCard): PortResult = PortResult.Unsupported
    override suspend fun home(greeting: String, suggestions: List<Suggestion>): PortResult = PortResult.Unsupported
    override suspend fun history(query: HistoryQuery, page: HistoryPage): PortResult = PortResult.Unsupported
    override suspend fun topic(topic: HistoryItem.Topic): PortResult = PortResult.Unsupported

    override suspend fun exit(): PortResult {
        if (view.value == null) return PortResult.Ok
        view.value = null
        return screens.close(G1Screen.EvenAi) {
            val r = status(END)
            // The "ok" to that says nothing; this does.
            if (alive() == true) screens.exit() else r
        }
    }

    /** For the whole connection. */
    suspend fun run() = coroutineScope {
        launch { view.map { it?.id }.distinctUntilChanged().collectLatest { if (it != null) keepAlive() } }
        launch {
            view.map { v -> v?.id?.takeIf { v.holding } }.distinctUntilChanged().collectLatest { holding ->
                if (holding == null) return@collectLatest
                // The glasses do not always report the release.
                delay(LONGEST_HOLD)
                view.update { it?.copy(holding = false) }
                requests.tryEmit(EvenAiRequest.SpeechEnded(timedOut = true))
            }
        }
        draw()
    }

    private suspend fun keepAlive() {
        var gone = 0
        while (true) {
            delay(ALIVE_EVERY)
            gone = if (alive() == false) gone + 1 else 0
            if (gone < GONE_AFTER) continue
            screens.lost()
            return closed()
        }
    }

    /** Whether the right arm has a session open; null without an answer. */
    private suspend fun alive(): Boolean? {
        val seq = transport.seq()
        val frame = G1Frames.framed(G1Op.AI_ALIVE, seq, 0x05, G1Frames.bytes(seq))
        transport.ask(Lens.Left, frame)
        return transport.ask(Lens.Right, frame)?.let { it[5] == G1Op.ACK_OK }
    }

    /** Always draws the newest state, so a fast answer costs no more screens than the link can carry. */
    private suspend fun draw() {
        var drawn: Pair<Int, ByteArray>? = null
        while (true) {
            val v = view.first { it != null && (it.text.isNotBlank() || it.prompt != null) }!!
            val body = if (v.prompt != null) null else window(v)
            val r = when {
                v.prompt != null -> say(v.prompt)
                drawn?.first == v.id && drawn.second.contentEquals(body!!.second) -> PortResult.Ok
                else -> answer(body!!.first, body.second)
            }
            if (r != PortResult.Ok) log("G1 Even AI: not shown: $r")
            drawn = body?.let { v.id to it.second }
            val moving = !v.manual && v.prompt == null && v.top < lastTop(v)
            val wait = when {
                moving -> SCROLL_EVERY
                !v.final -> Duration.INFINITE
                v.prompt != null -> PROMPT_TIME
                v.manual -> maxOf(READING, exitAfter.value)
                else -> exitAfter.value
            }
            // While it scrolls, more text does not restart the clock of the line being read.
            val changed = withTimeoutOrNull(wait) {
                view.first { n -> if (moving) n == null || n.id != v.id || n.manual || n.answering != v.answering || n.prompt != null else n != v }
            }
            if (changed != null || view.value == null) continue
            if (moving) {
                view.update { if (it != null && it.id == v.id && !it.manual && it.top == v.top) it.copy(top = it.top + 1) else it }
                requests.tryEmit(EvenAiRequest.Activity)
            } else if (view.value == v) {
                exit()
                requests.tryEmit(EvenAiRequest.Closed)
            }
        }
    }

    /** The two header bytes and the text of the lines on screen. */
    private fun window(v: View): Pair<ByteArray, ByteArray> {
        val lines = lines(v)
        val shown = lines.drop(v.top).take(G1Layout.LINES).map { it.text }
        if (lines.size <= SHORT) return G1Frames.bytes(0, 0, WHOLE) to (shown.joinToString("") { "$it\n" } + "\n").encodeToByteArray()
        val whole = lines.size <= G1Layout.LINES
        val progress = if (whole) WHOLE else minOf(FULL, FULL * v.top / (lines.size - G1Layout.LINES))
        val over = if (whole) 0 else 1
        return G1Frames.bytes(over, 0, progress) to shown.joinToString("") { "$it\n" }.encodeToByteArray()
    }

    private suspend fun answer(header: ByteArray, text: ByteArray): PortResult {
        val seq = transport.seq()
        val parts = if (header[2] == WHOLE.toByte() && text.size <= ONE_PART) listOf(text)
        else G1Layout.parts(text.decodeToString().trimEnd('\n').split('\n')).map { it.encodeToByteArray() }
        return transport.both(
            parts.mapIndexed { i, p -> G1Frames.framed(G1Op.AI, seq, ANSWER, G1Frames.le16(parts.size) + G1Frames.le16(i + 1) + header + p) },
        )
    }

    private suspend fun say(p: Pair<Int, String>): PortResult =
        transport.both(G1Frames.framed(G1Op.AI, transport.seq(), MESSAGE, G1Frames.bytes(1, 0, 1, 0, p.first) + p.second.encodeToByteArray()))

    private suspend fun status(s: Int): PortResult = transport.both(G1Frames.framed(G1Op.AI, transport.seq(), STATUS, G1Frames.bytes(s)))

    private fun lines(v: View) = G1Layout.lines(G1Text.clean(v.text))
    private fun lastTop(v: View) = maxOf(0, lines(v).size - G1Layout.LINES)

    private fun next(): Int {
        sessions.update { it + 1 }
        return sessions.value
    }

    private inline fun edit(change: (View) -> View): PortResult {
        var open = false
        view.update { v -> v?.let(change).also { open = it != null } }
        return if (open) PortResult.Ok else PortResult.NotConnected
    }

    /** The official app's message numbers: 19 network, 18 everything that went wrong with the question. */
    private fun message(prompt: AiPrompt): Pair<Int, String> = when (prompt) {
        AiPrompt.NetworkError -> NETWORK to "Network error"
        AiPrompt.Disconnected -> NETWORK to "The phone is not connected"
        AiPrompt.ServerError, AiPrompt.AiServerError -> NETWORK to "The AI service did not answer"
        AiPrompt.SpeechServerError -> NETWORK to "The speech service did not answer"
        AiPrompt.NotUnderstood -> TROUBLE to "Sorry, I did not hear anything"
        AiPrompt.Unsupported -> TROUBLE to "Not supported on these glasses"
        AiPrompt.AudioError -> TROUBLE to "The microphone did not work"
        AiPrompt.ActionFailed -> TROUBLE to "That did not work"
    }

    private companion object {
        /** Sub-commands of 0x54. */
        const val STATUS = 0x01
        const val HEARD = 0x02
        const val ANSWER = 0x03
        const val MESSAGE = 0x04

        const val END = 0
        const val LISTEN = 1
        const val PREPARE = 3

        const val NETWORK = 19
        const val TROUBLE = 18

        /** Up to three lines go out as one part with an empty line after them. */
        const val SHORT = 3
        const val ONE_PART = 220
        const val WHOLE = 0xFF
        const val FULL = 100

        /** As the official app: heartbeat, how long an answer and a message stay. */
        val ALIVE_EVERY: Duration = 5.seconds
        val EXIT_AFTER: Duration = 9.seconds
        val PROMPT_TIME: Duration = 4.seconds
        const val GONE_AFTER = 2

        /** The firmware stops recording after 32 s. */
        val LONGEST_HOLD: Duration = 33.seconds

        /** Ours: about the pace of reading a line, and how long a page the wearer turned to stays. */
        val SCROLL_EVERY: Duration = 2.seconds
        val READING: Duration = 30.seconds
    }
}
