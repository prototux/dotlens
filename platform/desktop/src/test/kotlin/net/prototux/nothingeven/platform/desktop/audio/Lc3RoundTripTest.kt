package net.prototux.nothingeven.platform.desktop.audio

import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import net.prototux.nothingeven.core.device.audio.Lc3Params
import net.prototux.nothingeven.core.device.audio.NativeLc3Decoder
import net.prototux.nothingeven.core.device.audio.NativeLc3Encoder

/** liblc3 through the host build of the JNI shim (the `buildLc3Host` task), at the G2 mic's parameters. */
class Lc3RoundTripTest {
    private val native = Lc3Jni.library.getOrThrow()
    private val n = Lc3Params.FRAME_SAMPLES

    @Test
    fun aSineSurvivesEncodeAndDecode() {
        val input = ShortArray(FRAMES * n) { (AMPLITUDE * sin(2 * PI * TONE_HZ * it / Lc3Params.SAMPLE_RATE)).toInt().toShort() }
        val output = ShortArray(input.size)
        NativeLc3Encoder(native).use { enc ->
            NativeLc3Decoder(native).use { dec ->
                for (f in 0 until FRAMES) {
                    val frame = enc.encode(input.copyOfRange(f * n, (f + 1) * n))
                    assertEquals(Lc3Params.FRAME_BYTES, frame.size)
                    dec.decode(frame).copyInto(output, f * n)
                }
            }
        }
        // The codec delays the signal by a few milliseconds; compare at the best lag.
        val lag = (0..MAX_LAG).maxBy { correlation(input, output, it) }
        assertTrue(correlation(input, output, lag) > 0.95, "correlation ${correlation(input, output, lag)} at lag $lag")
        val gain = rms(output, n * SKIP_FRAMES, output.size) / rms(input, n * SKIP_FRAMES, input.size)
        assertTrue(gain in 0.8..1.2, "gain $gain")
    }

    @Test
    fun aLostFrameIsConcealedAtFullLength() {
        NativeLc3Decoder(native).use { assertEquals(n, it.decode(null).size) }
    }

    @Test
    fun framesOutsideTheBufferOrTooShortAreRejected() {
        NativeLc3Decoder(native).use { dec ->
            assertFailsWith<IllegalArgumentException> { dec.decode(ByteArray(Lc3Params.FRAME_BYTES), 20, Lc3Params.FRAME_BYTES) }
            assertFailsWith<IllegalArgumentException> { dec.decode(ByteArray(10), 0, 10) }
            assertFailsWith<IllegalArgumentException> { dec.decode(ByteArray(Lc3Params.FRAME_BYTES), -1, Lc3Params.FRAME_BYTES) }
        }
    }

    /** Normalized correlation of x and y shifted by [lag], past the codec's start-up frames. */
    private fun correlation(x: ShortArray, y: ShortArray, lag: Int): Double {
        var xy = 0.0
        var xx = 0.0
        var yy = 0.0
        for (i in n * SKIP_FRAMES until x.size - lag) {
            val a = x[i].toDouble()
            val b = y[i + lag].toDouble()
            xy += a * b
            xx += a * a
            yy += b * b
        }
        return if (xx == 0.0 || yy == 0.0) 0.0 else xy / sqrt(xx * yy)
    }

    private fun rms(s: ShortArray, from: Int, to: Int): Double =
        sqrt((from until to).sumOf { s[it].toDouble() * s[it] } / (to - from))

    private companion object {
        const val FRAMES = 50
        const val SKIP_FRAMES = 5
        const val MAX_LAG = 320
        const val TONE_HZ = 440.0
        const val AMPLITUDE = 8000.0
    }
}
