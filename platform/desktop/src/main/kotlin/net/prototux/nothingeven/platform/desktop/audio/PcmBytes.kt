package net.prototux.nothingeven.platform.desktop.audio

import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.Line
import javax.sound.sampled.LineUnavailableException
import net.prototux.nothingeven.core.device.audio.AudioException

/** Signed 16-bit little-endian PCM, the format both javax.sound lines are opened with. */
internal object PcmBytes {
    fun format(sampleRate: Int, channels: Int) = AudioFormat(sampleRate.toFloat(), 16, channels, true, false)

    fun toShorts(bytes: ByteArray, length: Int): ShortArray =
        ShortArray(length / 2) { i -> ((bytes[2 * i].toInt() and 0xFF) or (bytes[2 * i + 1].toInt() shl 8)).toShort() }

    fun toBytes(samples: ShortArray): ByteArray {
        val out = ByteArray(samples.size * 2)
        for ((i, s) in samples.withIndex()) {
            out[2 * i] = s.toByte()
            out[2 * i + 1] = (s.toInt() shr 8).toByte()
        }
        return out
    }

    /** A line of [type] for [format] from the mixer named [mixer] (or the system default), not yet opened. */
    fun <T : Line> line(type: Class<T>, format: AudioFormat, mixer: String?): T {
        val info = DataLine.Info(type, format)
        try {
            val line = if (mixer == null) {
                AudioSystem.getLine(info)
            } else {
                val found = AudioSystem.getMixerInfo().firstOrNull { it.name == mixer } ?: throw AudioException("no audio device named \"$mixer\"")
                AudioSystem.getMixer(found).getLine(info)
            }
            return type.cast(line)
        } catch (e: LineUnavailableException) {
            throw AudioException("audio device busy or missing: ${e.message}", e)
        } catch (e: IllegalArgumentException) {
            throw AudioException("audio device does not support $format", e)
        } catch (e: SecurityException) {
            throw AudioException("audio device not permitted: ${e.message}", e)
        }
    }

    /** Names of the mixers that offer lines of [type]. */
    fun mixers(type: Class<out Line>): List<String> =
        AudioSystem.getMixerInfo().filter { AudioSystem.getMixer(it).isLineSupported(Line.Info(type)) }.map { it.name }
}
