package net.prototux.nothingeven.core.data

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readLines
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.device.UnknownFrame
import net.prototux.nothingeven.core.link.BdAddr

@OptIn(kotlin.io.path.ExperimentalPathApi::class)
class FileStoresTest {
    private val dir: Path = createTempDirectory("ne-data")

    @AfterTest
    fun cleanUp() = dir.deleteRecursively()

    private val pairing = Pairing(
        model = GlassesModel.G2,
        lenses = mapOf(Lens.Left to BdAddr.of("02:00:00:A1:FA:4C"), Lens.Right to BdAddr.of("02:00:00:A1:FA:4D")),
        ring = BdAddr.of("02:00:00:B2:CD:50"),
        pairedAt = Instant.parse("2026-11-22T10:00:00Z"),
    )

    @Test
    fun pairingRoundTripsAndClears() = runTest {
        val store = FilePairingStore(dir.resolve("pairing.json"))
        assertNull(store.load())
        store.save(pairing)
        assertEquals(pairing, FilePairingStore(dir.resolve("pairing.json")).load())
        store.save(pairing.copy(ring = null))
        assertEquals(pairing.copy(ring = null), store.load())
        store.clear()
        assertNull(store.load())
        assertEquals(emptyList(), dir.listDirectoryEntries())
    }

    @Test
    fun anUnreadablePairingLoadsAsNullAndIsReported() = runTest {
        val logs = mutableListOf<String>()
        val file = dir.resolve("pairing.json")
        val store = FilePairingStore(file) { logs += it }
        file.writeText("{not json")
        assertNull(store.load())
        file.writeText("""{"model":"G2","lenses":{"Left":"zz"},"paired_at":"2026-11-22T10:00:00Z"}""")
        assertNull(store.load())
        assertEquals(2, logs.size, "$logs")
    }

    private fun frame(i: Int, raw: ByteArray = byteArrayOf(0xAA.toByte(), i.toByte())) =
        UnknownFrame(Instant.fromEpochSeconds(1_764_000_000L + i), GlassesModel.G2, 0xE0, 0x01, "2.0.5", raw)

    @Test
    fun unknownFramesAreJsonLines() = runTest {
        val log = JsonlUnknownLog(dir.resolve("unknown"))
        log.record(frame(1))
        log.record(UnknownFrame(Instant.fromEpochSeconds(0), GlassesModel.G2, 7, null, null, byteArrayOf()))
        val lines = dir.resolve("unknown").listDirectoryEntries().single().readLines()
        val first = Json.parseToJsonElement(lines[0]).jsonObject
        assertEquals("aa01", first.getValue("raw").jsonPrimitive.content)
        assertEquals(0xE0, first.getValue("channel").jsonPrimitive.int)
        assertEquals("2025-11-24T16:00:01Z", first.getValue("at").jsonPrimitive.content)
        assertEquals("""{"at":"1970-01-01T00:00:00Z","model":"G2","channel":7,"command":null,"firmware":null,"raw":""}""", lines[1])
    }

    @Test
    fun theLogRollsAndStaysUnderItsCap() = runTest {
        val logDir = dir.resolve("unknown")
        val log = JsonlUnknownLog(logDir, capBytes = 2_000, segmentBytes = 500)
        repeat(100) { log.record(frame(it)) }
        val segments = logDir.listDirectoryEntries().map { it.name }.sorted()
        assertTrue(segments.size in 4..5, "$segments")
        assertTrue(log.size() <= 2_000, "${log.size()}")
        assertTrue(segments.all { Files.size(logDir.resolve(it)) <= 500 })

        val export = dir.resolve("export/unknown.jsonl")
        assertEquals(log.size(), log.exportTo(export))
        val ats = export.readLines().map { Json.parseToJsonElement(it).jsonObject.getValue("at").jsonPrimitive.content }
        assertEquals(ats.sorted(), ats, "oldest first")
        assertEquals(frame(99).at.toString(), ats.last(), "newest kept")
        assertFalse(frame(0).at.toString() in ats, "oldest dropped")

        log.clear()
        assertEquals(0L, log.size())
        assertTrue(Files.exists(export), "the export is the user's file")
    }

    @Test
    fun theLogRefusesASegmentLargerThanItsCap() {
        assertFailsWith<IllegalArgumentException> { JsonlUnknownLog(dir, capBytes = 100, segmentBytes = 200) }
    }
}
