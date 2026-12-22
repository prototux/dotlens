package net.prototux.dotlens.device.g1.ports

import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import net.prototux.dotlens.core.device.LanguagePair
import net.prototux.dotlens.core.device.Lens
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.TranscribePort
import net.prototux.dotlens.core.device.TranscribeRequest
import net.prototux.dotlens.core.device.TranslateLanguage
import net.prototux.dotlens.core.device.TranslatePort
import net.prototux.dotlens.core.device.TranslateRequest
import net.prototux.dotlens.device.g1.G1Frames
import net.prototux.dotlens.device.g1.G1Layout
import net.prototux.dotlens.device.g1.G1Op
import net.prototux.dotlens.device.g1.G1Screen
import net.prototux.dotlens.device.g1.G1Screens
import net.prototux.dotlens.device.g1.G1Text
import net.prototux.dotlens.device.g1.G1Transport

/** The last lines of a talk: finished ones, then the growing one. Not for two callers at once. */
private class Captions(private val lines: Int) {
    private val done = ArrayDeque<String>()

    fun add(text: String, final: Boolean): List<String> {
        val t = G1Text.clean(text).trim()
        val all = (done + t).filter { it.isNotEmpty() }
        if (final && t.isNotEmpty()) {
            done += t
            while (done.size > lines) done.removeFirst()
        }
        return all.flatMap { p -> G1Layout.lines(p, G1Layout.CAPTION_WIDTH).map { it.text } }.takeLast(lines)
    }

    fun clear() = done.clear()
}

/**
 * The G1's Translate (commands 0x1C, 0x0F, 0x0D): the translation while the head is level, what was heard while it is
 * up. Its microphone does not open once this screen is up, so [mic] is taken first and kept for the session.
 */
internal class G1TranslatePort(private val transport: G1Transport, private val screens: G1Screens, private val mic: G1Mic?) : TranslatePort {
    @Volatile
    private var languages: ByteArray? = null
    private var holdsMic = false
    private val heard = Captions(G1Layout.LINES)
    private val translated = Captions(G1Layout.LINES)
    override val requests = MutableSharedFlow<TranslateRequest>(extraBufferCapacity = 32, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    val active: Boolean get() = languages != null

    override suspend fun open(pair: LanguagePair, languages: List<TranslateLanguage>): PortResult {
        screens.claim(G1Screen.Translation).let { if (it != PortResult.Ok) return it }
        heard.clear()
        translated.clear()
        if (!holdsMic) holdsMic = mic?.hold() ?: false
        val codes = codes(pair)
        val r = transport.both(G1Frames.bytes(G1Op.TRANSLATE_STATE, 0) + codes)
        // These open the screen.
        val shown = if (r == PortResult.Ok) text(G1Op.HEARD, listOf("")) else r
        if (shown != PortResult.Ok) return shown.also { release(); screens.close(G1Screen.Translation) }
        this.languages = codes
        return text(G1Op.TRANSLATED, listOf(""))
    }

    /** A growing line has no translation yet: only what was heard changes. */
    override suspend fun result(source: String, translation: String, final: Boolean): PortResult {
        if (languages == null) return PortResult.NotConnected
        if (source.isNotBlank()) text(G1Op.HEARD, heard.add(source, final)).let { if (it != PortResult.Ok) return it }
        return if (final && translation.isNotBlank()) text(G1Op.TRANSLATED, translated.add(translation, final = true)) else PortResult.Ok
    }

    override suspend fun close(): PortResult {
        val codes = languages ?: return PortResult.Ok
        languages = null
        transport.both(G1Frames.bytes(G1Op.TRANSLATE_STATE, 1) + codes)
        release()
        return screens.close(G1Screen.Translation)
    }

    suspend fun closed() {
        if (languages == null) return
        languages = null
        requests.tryEmit(TranslateRequest.Closed)
        release()
    }

    private suspend fun release() {
        if (holdsMic) mic?.letGo()
        holdsMic = false
    }

    private suspend fun text(op: Int, lines: List<String>): PortResult {
        val seq = transport.seq()
        var bytes = lines.joinToString("\r").ifEmpty { "\r" }.encodeToByteArray()
        if (bytes.size > G1Layout.MAX_TEXT) bytes = lines.takeLast(FEWER_LINES).joinToString("\r").encodeToByteArray()
        val chunks = G1Frames.textChunks(bytes, CHUNK)
        // Three zeros: draw it all anew. The right arm's answer comes late and can get lost.
        return transport.both(chunks.mapIndexed { i, c -> G1Frames.bytes(op, seq, chunks.size, i, 0, 0, 0) + c }, rightMayBeSilent = true)
    }

    /**
     * The glasses show one text for both only when the languages are the same, so an unknown one gets any other
     * number: they do not translate, the numbers are only a label.
     */
    private fun codes(pair: LanguagePair): ByteArray {
        val to = code(pair.target) ?: ENGLISH
        val from = code(pair.source)?.takeIf { it != to } ?: if (to == ENGLISH) CHINESE else ENGLISH
        return G1Frames.bytes(from, to)
    }

    private fun code(key: String): Int? = LANGUAGES[key.substringBefore('-').substringBefore('_').uppercase()]

    private companion object {
        const val CHUNK = 193
        const val FEWER_LINES = 3
        const val CHINESE = 1
        const val ENGLISH = 2
        val LANGUAGES = mapOf(
            "CN" to CHINESE, "ZH" to CHINESE, "EN" to ENGLISH, "JP" to 3, "JA" to 3, "KR" to 4, "KO" to 4, "FR" to 5, "DE" to 6,
            "ES" to 7, "RU" to 8, "NL" to 9, "NO" to 10, "NB" to 10, "DK" to 11, "DA" to 11, "SV" to 12, "FI" to 13, "IT" to 14,
            "AR" to 15, "HI" to 16, "BN" to 17, "HK" to 18, "YUE" to 18, "PL" to 19, "CZ" to 20, "CS" to 20, "TR" to 21,
            "PT" to 22, "UK" to 23, "EL" to 24, "HU" to 25,
        )
    }
}

/** The G1's Transcribe (commands 0x52, 0x53): the last four lines. */
internal class G1TranscribePort(private val transport: G1Transport, private val screens: G1Screens) : TranscribePort {
    private val open = MutableStateFlow(false)
    private val captions = Captions(LINES)
    override val requests = MutableSharedFlow<TranscribeRequest>(extraBufferCapacity = 32, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    val active: Boolean get() = open.value

    override suspend fun open(): PortResult {
        screens.claim(G1Screen.Transcription).let { if (it != PortResult.Ok) return it }
        captions.clear()
        val r = status(START)
        if (r == PortResult.Ok) open.value = true else screens.close(G1Screen.Transcription)
        return r
    }

    override suspend fun caption(text: String, final: Boolean): PortResult {
        if (!open.value) return PortResult.NotConnected
        val parts = captions.add(text, final).chunked(LINES / 2).ifEmpty { return PortResult.Ok }
        return transport.both(
            parts.mapIndexed { i, p ->
                val header = G1Frames.le16(parts.size) + G1Frames.le16(i + 1) + ByteArray(FLAGS)
                // The break between two parts is sent too, as Even AI's answers do; the notes do not say if the glasses add one.
                val end = if (i < parts.lastIndex) "\n" else ""
                G1Frames.framed(G1Op.TRANSCRIBE, transport.seq(), TEXT, header + (p.joinToString("\n") + end).encodeToByteArray())
            },
        )
    }

    override suspend fun close(): PortResult {
        open.value = false
        return screens.close(G1Screen.Transcription) { status(END) }
    }

    fun closed() {
        if (!open.value) return
        open.value = false
        requests.tryEmit(TranscribeRequest.Closed)
    }

    /** The glasses close it after 30 s of silence, and say in this answer when they have. */
    suspend fun run(): Nothing = open.collectLatest { isOpen ->
        while (isOpen) {
            delay(ALIVE_EVERY)
            val frame = G1Frames.framed(G1Op.TRANSCRIBE_ALIVE, transport.seq(), 0x03, G1Frames.bytes(0))
            transport.ask(Lens.Left, frame)
            if (transport.ask(Lens.Right, frame)?.get(5) == G1Op.ACK_FAIL) {
                screens.lost()
                closed()
            }
        }
    }

    private suspend fun status(s: Int): PortResult = transport.both(G1Frames.framed(G1Op.TRANSCRIBE, transport.seq(), STATUS, G1Frames.bytes(s)))

    private companion object {
        const val LINES = 4
        const val STATUS = 1
        const val TEXT = 2
        const val END = 0
        const val START = 1

        /** Animation, picture and low-light flags: all off. */
        const val FLAGS = 3
        val ALIVE_EVERY = 5.seconds
    }
}
