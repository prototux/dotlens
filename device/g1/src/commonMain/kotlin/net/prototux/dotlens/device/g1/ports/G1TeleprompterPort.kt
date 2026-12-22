package net.prototux.dotlens.device.g1.ports

import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import net.prototux.dotlens.core.device.Lens
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.TeleprompterMode
import net.prototux.dotlens.core.device.TeleprompterPort
import net.prototux.dotlens.core.device.TeleprompterRequest
import net.prototux.dotlens.core.device.TeleprompterScript
import net.prototux.dotlens.core.device.TeleprompterStart
import net.prototux.dotlens.device.g1.G1Frames
import net.prototux.dotlens.device.g1.G1Layout
import net.prototux.dotlens.device.g1.G1Line
import net.prototux.dotlens.device.g1.G1Op
import net.prototux.dotlens.device.g1.G1Screen
import net.prototux.dotlens.device.g1.G1Screens
import net.prototux.dotlens.device.g1.G1Text
import net.prototux.dotlens.device.g1.G1Transport

/**
 * The G1's teleprompter (command 0x09). The phone breaks the script into lines and sends the five on screen; it also
 * moves them: by time, after the speaker, or a screen per tap (right arm on, left arm back) in every mode.
 */
internal class G1TeleprompterPort(private val transport: G1Transport, private val screens: G1Screens, private val log: (String) -> Unit) :
    TeleprompterPort {
    private class Session(val lines: List<G1Line>, val start: TeleprompterStart, var top: Int)

    private val session = MutableStateFlow<Session?>(null)
    override val requests = MutableSharedFlow<TeleprompterRequest>(extraBufferCapacity = 32, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    val active: Boolean get() = session.value != null

    /** These glasses have no script list: the first one starts, and with none they say so. */
    override suspend fun list(scripts: List<TeleprompterScript>, mode: TeleprompterMode): PortResult {
        val first = scripts.firstOrNull()
            ?: return transport.postBoth(G1Frames.framed(G1Op.CANNOT_START, transport.seq(), TELEPROMPTER, G1Frames.bytes(1)))
        requests.tryEmit(TeleprompterRequest.Select(first.id))
        return PortResult.Ok
    }

    override suspend fun start(start: TeleprompterStart): PortResult {
        val lines = G1Layout.lines(sameLength(start.text)).map { it.copy(text = G1Text.clean(it.text)) }
        if (lines.isEmpty()) return PortResult.Rejected(null, "the script is empty")
        screens.claim(G1Screen.Teleprompter).let { if (it != PortResult.Ok) return it }
        val s = Session(lines, start, lineAt(lines, start.startAt).coerceAtMost(last(lines)))
        val r = open(s)
        if (r != PortResult.Ok) {
            // A start the glasses dropped leaves something behind that only this clears.
            stopFrame()
            screens.close(G1Screen.Teleprompter)
            return r
        }
        session.value = s
        return PortResult.Ok
    }

    private suspend fun open(s: Session): PortResult {
        val mode = when (s.start.mode) {
            TeleprompterMode.Auto -> 0
            TeleprompterMode.Manual -> 1
            TeleprompterMode.Ai -> 2
        }
        val countdown = s.start.countdown.inWholeSeconds.toInt().coerceIn(0, MAX_COUNTDOWN) + 1
        val r = transport.both(
            frames(START, s, s.top, G1Frames.bytes(countdown, MODE_FLAG or mode, progress(s, s.top))),
            rightMayBeSilent = true,
        )
        if (r != PortResult.Ok) return r
        // The left arm says yes to a start that was dropped; only the screen itself tells.
        val shown = screens.shown()
        return if (shown == null || shown == G1Screen.Teleprompter.id) PortResult.Ok
        else PortResult.Rejected(shown, "the glasses did not open the teleprompter")
    }

    override suspend fun follow(position: Int): PortResult {
        val s = session.value ?: return PortResult.NotConnected
        val line = lineAt(s.lines, position)
        s.top = line
        // Where the spoken word is in the text on screen.
        val at = (position - s.lines[line].start).coerceIn(0, s.lines[line].text.length)
        return transport.both(frames(SCREEN, s, line, G1Frames.bytes(progress(s, line)) + G1Frames.le16(at)), rightMayBeSilent = true)
    }

    override suspend fun stop(): PortResult {
        session.value = null
        return screens.close(G1Screen.Teleprompter, ::stopFrame)
    }

    fun closed() {
        if (session.value == null) return
        session.value = null
        requests.tryEmit(TeleprompterRequest.Closed)
    }

    suspend fun tap(lens: Lens) {
        val s = session.value ?: return
        val top = (s.top + if (lens == Lens.Left) -G1Layout.LINES else G1Layout.LINES).coerceIn(0, last(s.lines))
        if (top == s.top) return
        move(s, top, SCREEN)
        requests.tryEmit(TeleprompterRequest.Scrolled(s.lines[top].start))
    }

    suspend fun run(): Nothing = session.collectLatest { s ->
        if (s == null) return@collectLatest
        coroutineScope {
            if (s.start.mode == TeleprompterMode.Auto) launch { scroll(s) }
            watch(s)
        }
    }

    private suspend fun scroll(s: Session) {
        delay(s.start.countdown)
        while (true) {
            val words = s.lines[s.top].text.split(' ').count { it.isNotBlank() }
            delay(maxOf(SHORTEST_LINE, 1.minutes * words / s.start.wordsPerMinute.coerceAtLeast(1)))
            if (s.top < last(s.lines)) move(s, s.top + 1, ONE_ROW)
        }
    }

    /** Without the heartbeat the glasses give up after some 20 s; its answer says nothing about the screen. */
    private suspend fun watch(s: Session) {
        var gone = 0
        while (true) {
            val seq = transport.seq()
            transport.post(Lens.Right, G1Frames.framed(G1Op.HEARTBEAT, seq, 0x04, G1Frames.bytes(seq)))
            val shown = screens.shown()
            gone = if (shown == null || shown == G1Screen.Teleprompter.id) 0 else gone + 1
            if (gone >= GONE_AFTER && session.value === s) {
                screens.lost()
                return closed()
            }
            delay(ALIVE_EVERY)
        }
    }

    private suspend fun move(s: Session, top: Int, how: Int) {
        s.top = top
        val r = transport.both(frames(how, s, top, G1Frames.bytes(progress(s, top), 0, 0)), rightMayBeSilent = true)
        if (r != PortResult.Ok) log("G1 teleprompter: line ${top + 1} not shown: $r")
    }

    /** The lines on screen in parts, [header] after the part numbers and eight zero bytes at the end. */
    private fun frames(sub: Int, s: Session, top: Int, header: ByteArray): List<ByteArray> {
        val parts = G1Layout.parts(s.lines.drop(top).take(G1Layout.LINES).map { it.text })
        return parts.mapIndexed { i, p ->
            val end = if (i == parts.lastIndex) ByteArray(TRAILER) else ByteArray(0)
            G1Frames.framed(
                G1Op.TELEPROMPTER, transport.seq(), sub,
                G1Frames.le16(parts.size) + G1Frames.le16(i + 1) + header + p.encodeToByteArray() + end,
            )
        }
    }

    private suspend fun stopFrame(): PortResult = transport.both(G1Frames.framed(G1Op.TELEPROMPTER, transport.seq(), STOP, G1Frames.bytes(1)))

    private fun progress(s: Session, top: Int): Int {
        val shown = if (s.start.mode == TeleprompterMode.Ai) AI_LINES else G1Layout.LINES
        return if (s.lines.size <= shown) FULL else minOf(FULL, FULL * top / (s.lines.size - shown))
    }

    private fun last(lines: List<G1Line>) = maxOf(0, lines.size - G1Layout.LINES)
    private fun lineAt(lines: List<G1Line>, position: Int) = lines.indexOfLast { it.start <= position }.coerceAtLeast(0)

    /** Positions are offsets into the script, so nothing may change its length before the lines are cut. */
    private fun sameLength(text: String) = text.map { if (it == '\t' || it == '\r') ' ' else it }.joinToString("")

    private companion object {
        /** Sub-commands of 0x09. */
        const val START = 1
        const val SCREEN = 3
        const val STOP = 5
        const val ONE_ROW = 7

        /** This function in [G1Op.CANNOT_START]. */
        const val TELEPROMPTER = 2
        const val MODE_FLAG = 0x80
        const val MAX_COUNTDOWN = 60
        const val TRAILER = 8
        const val AI_LINES = 2
        const val FULL = 100
        const val GONE_AFTER = 2
        val ALIVE_EVERY = 2.seconds

        /** Ours: empty lines and one-word lines still take a moment. */
        val SHORTEST_LINE = 700.milliseconds
    }
}
