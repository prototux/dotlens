package net.prototux.nothingeven.core.providers

import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.providers.audio.leBytes
import net.prototux.nothingeven.core.providers.audio.Wav
import net.prototux.nothingeven.core.providers.http.apiRoot
import net.prototux.nothingeven.core.providers.http.readSseData
import net.prototux.nothingeven.core.providers.tts.PcmReader
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class AudioAndEndpointTest {
    @Test
    fun apiRootAcceptsTheWaysPeopleWriteAServer() {
        assertEquals("http://h:12000/v1", apiRoot("http://h:12000"))
        assertEquals("http://h:12000/v1", apiRoot("http://h:12000/"))
        assertEquals("http://h:12000/v1", apiRoot("http://h:12000/v1/"))
        assertEquals("http://h:12000/v1", apiRoot("http://h:12000/v1/chat/completions"))
        assertEquals("http://h:12000/v1", apiRoot("http://h:12000/v1/audio/transcriptions"))
        assertEquals("https://h/api/openai", apiRoot("https://h/api/openai"), "a base with its own path is taken literally")
    }

    @Test
    fun wavHeaderRoundTripsAndWaitsForMoreBytes() {
        val pcm = byteArrayOf(1, 2, 3, 4)
        val wav = Wav.encode(pcm, 16_000)
        assertEquals(Wav.HEADER_BYTES + pcm.size, wav.size)
        assertEquals(Wav.Header.NeedMore, Wav.header(wav.copyOf(30)))
        val found = assertIs<Wav.Header.Found>(Wav.header(wav)).format
        assertEquals(Wav.Format(16_000, 1, Wav.HEADER_BYTES), found)
        assertContentEquals(pcm, wav.copyOfRange(found.dataOffset, wav.size))
        assertIs<Wav.Header.Invalid>(Wav.header("NOTAWAVEFILE....".encodeToByteArray()))
    }

    @Test
    fun streamedWavWithUnknownSizesAndAListChunkIsRead() {
        val plain = Wav.encode(ByteArray(0), 24_000, channels = 2)
        // Streaming servers write 0xFFFFFFFF sizes and may put a LIST chunk before data.
        val list = "LIST".encodeToByteArray() + byteArrayOf(2, 0, 0, 0) + byteArrayOf(0, 0)
        val head = plain.copyOfRange(0, 36) + list + "data".encodeToByteArray() + byteArrayOf(-1, -1, -1, -1)
        val reader = PcmReader(null)
        // The header arrives split, then audio with half a stereo frame left over.
        assertEquals(PcmReader.Out.Audio(null), reader.feed(head.copyOf(20)))
        val first = assertIs<PcmReader.Out.Audio>(reader.feed(head.copyOfRange(20, head.size) + byteArrayOf(1, 2, 3, 4, 5, 6)))
        val chunk = first.chunk!!
        assertEquals(24_000, chunk.sampleRate)
        assertEquals(2, chunk.channels)
        assertContentEquals(byteArrayOf(1, 2, 3, 4), chunk.leBytes())
        val second = assertIs<PcmReader.Out.Audio>(reader.feed(byteArrayOf(7, 8)))
        assertContentEquals(byteArrayOf(5, 6, 7, 8), second.chunk!!.leBytes())
    }

    @Test
    fun sseReaderJoinsDataLinesAndSkipsCommentsAndFields() = runTest {
        val stream = ": keep-alive\n\nevent: message\ndata: {\"a\":1}\n\ndata: line1\ndata: line2\nid: 7\n\ndata: last"
        val got = mutableListOf<String>()
        ByteReadChannel(stream).readSseData { got += it; true }
        assertEquals(listOf("{\"a\":1}", "line1\nline2", "last"), got)
    }

    @Test
    fun sseReaderStopsWhenAsked() = runTest {
        val got = mutableListOf<String>()
        ByteReadChannel("data: 1\n\ndata: 2\n\n").readSseData { got += it; false }
        assertEquals(listOf("1"), got)
        assertNull(got.getOrNull(1))
    }
}
