package net.prototux.dotlens.device.g1.ports

import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.dotlens.core.device.Lens
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.audio.Lc3DecoderFactory
import net.prototux.dotlens.core.device.audio.Lc3Params
import net.prototux.dotlens.core.device.audio.Pcm16k
import net.prototux.dotlens.core.device.notes.QuickNote
import net.prototux.dotlens.core.device.notes.QuickNotePort
import net.prototux.dotlens.core.device.notes.Recording
import net.prototux.dotlens.device.g1.G1Frames
import net.prototux.dotlens.device.g1.G1Inbound
import net.prototux.dotlens.device.g1.G1Op
import net.prototux.dotlens.device.g1.G1Screen
import net.prototux.dotlens.device.g1.G1Screens
import net.prototux.dotlens.device.g1.G1Text
import net.prototux.dotlens.device.g1.G1Transport

/**
 * Quick notes (command 0x1E): four texts for the dashboard, and up to four recordings of some 35 s which the wearer
 * makes by holding the right touch bar, with or without the phone. The right arm keeps the recordings.
 */
internal class G1QuickNotePort(
    private val transport: G1Transport,
    private val screens: G1Screens,
    private val decoders: Lc3DecoderFactory?,
    private val log: (String) -> Unit,
) : QuickNotePort {
    override val slots = 4
    override val recordings = MutableSharedFlow<List<Recording>>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    private val downloads = Mutex()
    private val dictating = MutableStateFlow(false)

    /** Parts of the recording being fetched. */
    private val parts = Channel<G1Inbound>(Channel.UNLIMITED)

    /** Called for everything the glasses send with 0x1E or 0x21; never blocks. */
    fun onInbound(m: G1Inbound) {
        when {
            m.command == G1Op.NEW_RECORDING && m[4] == LIST -> recordings.tryEmit(parse(m))
            m.command == G1Op.NOTES && m[4] == DOWNLOAD && m.bytes.size > AUDIO_AT -> parts.trySend(m)
        }
    }

    override suspend fun show(slot: Int, note: QuickNote?): PortResult {
        if (slot !in 0 until slots) return PortResult.Rejected(null, "there are $slots notes")
        val title = G1Text.field(note?.title.orEmpty(), MAX_TITLE)
        val body = G1Text.clean(note?.body.orEmpty()).trim().encodeToByteArray().let { G1Frames.textChunks(it, MAX_BODY).first() }
        val mode = when {
            title.isEmpty() && body.isEmpty() -> 0
            title.isEmpty() -> 2
            body.isEmpty() -> 3
            else -> 1
        }
        val id = slot + 1
        val content = G1Frames.bytes(id, mode, body.size) + body.orZero() + G1Frames.le16(title.size) + title.orZero()
        val chunks = G1Frames.chunks(content, CHUNK)
        return transport.both(chunks.mapIndexed { i, c -> frame(TEXT, G1Frames.le16(id) + G1Frames.le16(i + 1) + c) })
    }

    override suspend fun list(): List<Recording>? = transport.ask(Lens.Right, frame(LIST, G1Frames.bytes(1)))?.let(::parse)

    override suspend fun fetch(recording: Recording): Pcm16k? = downloads.withLock {
        val lc3 = decoders ?: return@withLock null
        while (parts.tryReceive().isSuccess) Unit
        if (transport.post(Lens.Right, frame(DOWNLOAD, G1Frames.bytes(recording.id))) != PortResult.Ok) return@withLock null
        val got = HashMap<Int, ByteArray>()
        val whole = withTimeoutOrNull(LONGEST) {
            while (true) {
                val m = withTimeoutOrNull(QUIET) { parts.receive() } ?: return@withTimeoutOrNull false
                if (m[9] != recording.id) continue
                got[m[7] or (m[8] shl 8)] = m.bytes.copyOfRange(AUDIO_AT, m.bytes.size)
                if (got.size >= (m[5] or (m[6] shl 8))) break
            }
            true
        }
        val audio = got.entries.sortedBy { it.key }.fold(ByteArray(0)) { all, e -> all + e.value }
        if (whole != true || crc32(audio) != recording.key) {
            log("G1 notes: recording ${recording.id} did not arrive whole (${audio.size} B)")
            return@withLock null
        }
        lc3.create().use { d ->
            val frames = audio.size / FRAME_BYTES
            val out = ShortArray(frames * Lc3Params.FRAME_SAMPLES)
            for (i in 0 until frames) d.decode(audio, i * FRAME_BYTES, FRAME_BYTES).copyInto(out, i * Lc3Params.FRAME_SAMPLES)
            Pcm16k(out)
        }
    }

    /** Never without a real id: 5 to 255 delete every recording. */
    override suspend fun delete(recording: Recording): PortResult =
        if (recording.id !in 1..slots) PortResult.Rejected(null, "no recording ${recording.id}")
        else transport.one(Lens.Right, frame(DELETE, G1Frames.bytes(recording.id)))

    override suspend fun startDictation(): PortResult {
        screens.claim(G1Screen.QuickNote).let { if (it != PortResult.Ok) return it }
        val r = transport.both(frame(DICTATION, G1Frames.bytes(1)))
        if (r == PortResult.Ok) dictating.value = true else screens.close(G1Screen.QuickNote)
        return r
    }

    override suspend fun dictated(text: String, final: Boolean): PortResult {
        if (!dictating.value) return PortResult.NotConnected
        val chunks = G1Frames.textChunks(G1Text.clean(text).encodeToByteArray(), DICTATED_CHUNK)
        return transport.both(
            chunks.mapIndexed { i, c -> frame(DICTATED, G1Frames.le16(chunks.size) + G1Frames.le16(i + 1) + G1Frames.bytes(0, if (final) 1 else 0) + c) },
        )
    }

    override suspend fun stopDictation(): PortResult {
        dictating.value = false
        return screens.close(G1Screen.QuickNote) { transport.both(frame(DICTATED, G1Frames.bytes(1, 0, 1, 0, 1, 0, 0))) }
    }

    fun closed() {
        dictating.value = false
    }

    suspend fun run(): Nothing = dictating.collectLatest { on ->
        var beat = 0
        while (on) {
            delay(ALIVE_EVERY)
            val frame = frame(DICTATION_ALIVE, G1Frames.bytes(beat++ and 0x7F))
            transport.ask(Lens.Left, frame)
            transport.ask(Lens.Right, frame)
        }
    }

    private fun frame(sub: Int, payload: ByteArray) = G1Frames.framed(G1Op.NOTES, transport.seq(), sub, payload)
    private fun ByteArray.orZero() = if (isEmpty()) ByteArray(1) else this

    private fun parse(m: G1Inbound): List<Recording> = (0 until maxOf(0, m[5])).mapNotNull { i ->
        val at = RECORDS_AT + i * RECORD
        if (at + RECORD > m.bytes.size) return@mapNotNull null
        fun u32(o: Int) = (0..3).fold(0L) { v, b -> v or (m[o + b].toLong() shl (8 * b)) }
        Recording(m[at], u32(at + 5), Instant.fromEpochSeconds(u32(at + 1))).takeIf { it.id in 1..slots && it.key != 0L }
    }

    private companion object {
        /** Sub-commands of 0x1E. */
        const val LIST = 1
        const val DOWNLOAD = 2
        const val TEXT = 3
        const val DELETE = 4
        const val DICTATION = 7
        const val DICTATED = 8
        const val DICTATION_ALIVE = 9

        const val RECORDS_AT = 6
        const val RECORD = 9
        const val AUDIO_AT = 10
        const val FRAME_BYTES = 20
        const val CHUNK = 171
        const val DICTATED_CHUNK = 180
        const val MAX_TITLE = 60

        /** Its length has one byte. */
        const val MAX_BODY = 255
        val QUIET = 2.seconds
        val ALIVE_EVERY = 5.seconds
        val LONGEST = 30.seconds

        fun crc32(data: ByteArray): Long {
            var crc = -1
            for (b in data) {
                crc = crc xor (b.toInt() and 0xFF)
                repeat(8) { crc = if (crc and 1 != 0) (crc ushr 1) xor POLYNOMIAL else crc ushr 1 }
            }
            return crc.inv().toLong() and 0xFFFFFFFFL
        }

        const val POLYNOMIAL = 0xEDB88320.toInt()
    }
}
