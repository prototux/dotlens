package net.prototux.nothingeven.core.providers.audio

/** RIFF/WAVE for PCM16: the upload format of `/audio/transcriptions`, and one answer format of `/audio/speech`. */
internal object Wav {
    const val HEADER_BYTES = 44

    /** Ported from evenapp v1 `backends/openai_compat.py` `pcm16_to_wav`. */
    fun encode(pcm: ByteArray, rate: Int, channels: Int = 1): ByteArray {
        val out = ByteArray(HEADER_BYTES + pcm.size)
        var i = 0
        fun ascii(s: String) { for (c in s) out[i++] = c.code.toByte() }
        fun le(v: Int, bytes: Int) { repeat(bytes) { out[i++] = (v ushr (8 * it)).toByte() } }
        ascii("RIFF"); le(36 + pcm.size, 4); ascii("WAVE")
        ascii("fmt "); le(16, 4); le(1, 2); le(channels, 2); le(rate, 4)
        le(rate * channels * 2, 4); le(channels * 2, 2); le(16, 2)
        ascii("data"); le(pcm.size, 4)
        pcm.copyInto(out, HEADER_BYTES)
        return out
    }

    data class Format(val rate: Int, val channels: Int, val dataOffset: Int)

    sealed interface Header {
        data class Found(val format: Format) : Header
        /** [start] does not hold the whole header yet. */
        data object NeedMore : Header
        data class Invalid(val why: String) : Header
    }

    /**
     * Reads the header at the start of a (possibly streamed) WAV. Streaming servers write `0xFFFFFFFF` or 0 as
     * the sizes, so sizes are ignored except to skip chunks before `data`.
     */
    fun header(start: ByteArray): Header {
        if (start.size < 12) return Header.NeedMore
        if (start.ascii(0) != "RIFF" || start.ascii(8) != "WAVE") return Header.Invalid("not a WAV file")
        var pos = 12
        var format: Pair<Int, Int>? = null
        while (true) {
            if (start.size < pos + 8) return Header.NeedMore
            val id = start.ascii(pos)
            val size = start.le32(pos + 4)
            val body = pos + 8
            when (id) {
                "fmt " -> {
                    if (start.size < body + 16) return Header.NeedMore
                    if (start.le16(body) != 1 || start.le16(body + 14) != 16) return Header.Invalid("not 16-bit PCM")
                    format = start.le32(body + 4) to start.le16(body + 2)
                }
                "data" -> {
                    val (rate, channels) = format ?: return Header.Invalid("data before fmt")
                    return Header.Found(Format(rate, channels, body))
                }
            }
            if (size < 0) return Header.Invalid("chunk $id has no size")
            pos = body + size + (size and 1)
        }
    }

    private fun ByteArray.ascii(at: Int) = (0 until 4).joinToString("") { this[at + it].toInt().toChar().toString() }
    private fun ByteArray.le16(at: Int) = (this[at].toInt() and 0xFF) or ((this[at + 1].toInt() and 0xFF) shl 8)
    private fun ByteArray.le32(at: Int) = le16(at) or (le16(at + 2) shl 16)
}
