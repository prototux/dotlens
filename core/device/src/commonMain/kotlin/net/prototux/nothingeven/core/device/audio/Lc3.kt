package net.prototux.nothingeven.core.device.audio

/**
 * LC3 as the G2 microphone sends it: 10 ms frames, 16 kHz mono, 40 bytes per frame (32 kbps), five frames per
 * notification (evenapp v1 `docs/AUDIO.md`, `PROTOCOL_V2.md` §6; used by v1 on hardware).
 */
object Lc3Params {
    const val FRAME_US = 10_000
    const val SAMPLE_RATE = Pcm16k.SAMPLE_RATE
    const val FRAME_SAMPLES = SAMPLE_RATE / 1000 * FRAME_US / 1000 // 160
    const val FRAME_BYTES = 40
}

/** One LC3 stream's decoder state. Not thread-safe: one stream, one decoder, one caller at a time. */
interface Lc3Decoder : AutoCloseable {
    /**
     * Decodes the [length] bytes of [frame] at [offset] into [Lc3Params.FRAME_SAMPLES] samples. A null frame
     * conceals one lost frame. Throws [IllegalArgumentException] for a length LC3 cannot carry.
     */
    fun decode(frame: ByteArray?, offset: Int = 0, length: Int = Lc3Params.FRAME_BYTES): ShortArray
}

/** Makes one decoder per stream (decoder state carries over between frames). */
fun interface Lc3DecoderFactory {
    fun create(): Lc3Decoder
}

/**
 * The raw calls of the liblc3 JNI shim (`platform/native/lc3/lc3_jni.c`). Each platform loads the library and
 * implements this; [NativeLc3Decoder] and [NativeLc3Encoder] own the handles. Handles are 0 on failure.
 */
interface Lc3Native {
    fun newDecoder(frameUs: Int, sampleRate: Int): Long
    fun newEncoder(frameUs: Int, sampleRate: Int): Long

    /** 0 decoded, 1 concealed, -1 bad arguments. */
    fun decode(handle: Long, frame: ByteArray?, offset: Int, length: Int, out: ShortArray): Int
    fun encode(handle: Long, pcm: ShortArray, bytes: Int): ByteArray?
    fun release(handle: Long)
}

class NativeLc3Decoder(private val native: Lc3Native) : Lc3Decoder {
    private var handle = native.newDecoder(Lc3Params.FRAME_US, Lc3Params.SAMPLE_RATE)
        .also { check(it != 0L) { "LC3 decoder setup failed" } }

    override fun decode(frame: ByteArray?, offset: Int, length: Int): ShortArray {
        check(handle != 0L) { "LC3 decoder closed" }
        val out = ShortArray(Lc3Params.FRAME_SAMPLES)
        require(native.decode(handle, frame, offset, length, out) >= 0) { "LC3 frame rejected ($length B at $offset)" }
        return out
    }

    override fun close() {
        if (handle != 0L) native.release(handle)
        handle = 0
    }
}

/** For tests and the sim's synthetic stream; the app never encodes (the G2 has no speaker). */
class NativeLc3Encoder(private val native: Lc3Native, private val bytes: Int = Lc3Params.FRAME_BYTES) : AutoCloseable {
    private var handle = native.newEncoder(Lc3Params.FRAME_US, Lc3Params.SAMPLE_RATE)
        .also { check(it != 0L) { "LC3 encoder setup failed" } }

    /** Encodes one frame of [Lc3Params.FRAME_SAMPLES] samples. */
    fun encode(pcm: ShortArray): ByteArray {
        check(handle != 0L) { "LC3 encoder closed" }
        require(pcm.size == Lc3Params.FRAME_SAMPLES) { "${pcm.size} samples, need ${Lc3Params.FRAME_SAMPLES}" }
        return requireNotNull(native.encode(handle, pcm, bytes)) { "LC3 encode failed" }
    }

    override fun close() {
        if (handle != 0L) native.release(handle)
        handle = 0
    }
}
