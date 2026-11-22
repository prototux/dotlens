package net.prototux.nothingeven.device.g2.firmware

import net.prototux.nothingeven.core.device.firmware.FirmwareDevice
import net.prototux.nothingeven.core.device.firmware.FirmwareFile
import net.prototux.nothingeven.core.device.firmware.PackageFormat
import net.prototux.nothingeven.core.device.firmware.payload
import net.prototux.nothingeven.device.g2.protocol.PbWriter
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EvenPackageInspectorTest {
    private val inspector = EvenPackageInspector()

    private fun file(bytes: ByteArray, zip: Map<String, ByteArray>? = null, name: String = "fw.bin") =
        FirmwareFile(name, bytes, sha256 = "00".repeat(32), crc32 = 0, zipEntries = zip)

    @Test
    fun aSimulatorImageGivesModelAndVersionButNoDecodedHeader() {
        val bytes = SimOtaImage.build("G2", "2.4.2.10", ByteArray(500) { 7 })
        val info = inspector.inspect(file(bytes))
        assertEquals(PackageFormat.SimulatedG2Ota, info.format)
        assertEquals(FirmwareDevice.Glasses, info.device)
        assertEquals("G2" to "2.4.2.10", info.model to info.version)
        assertFalse(info.headerDecoded)
        assertTrue(info.notes.single().contains("simulator"))
    }

    @Test
    fun aTamperedSimulatorImageIsNotOne() {
        val bytes = SimOtaImage.build("G2", "2.4.2.10", ByteArray(500) { 7 })
        bytes[bytes.size - 1] = 8
        assertEquals(PackageFormat.G2Ota, inspector.inspect(file(bytes)).format)
        assertNull(SimOtaImage.parse(bytes.copyOf(20)))
    }

    @Test
    fun anyOtherImageIsAG2ImageWithUnknownHeaderAndNoGuessedVersion() {
        val info = inspector.inspect(file(ByteArray(64) { it.toByte() }))
        assertEquals(PackageFormat.G2Ota, info.format)
        assertNull(info.version)
        assertNull(info.model)
        assertFalse(info.headerDecoded)
        assertTrue(info.notes.any { "C16" in it })
    }

    @Test
    fun aNordicZipIsARingPackageWithTheInitPacketVersion() {
        val manifest = """{"manifest": {"application": {"bin_file": "app.bin", "dat_file": "app.dat"}}}"""
        val init = PbWriter().varint(1, 14).varint(2, 52).varint(4, 0).encode()
        val dat = PbWriter().bytes(2, PbWriter().bytes(1, PbWriter().varint(1, 1).bytes(2, init).encode()).encode()).encode()
        val zip = mapOf("manifest.json" to manifest.encodeToByteArray(), "app.bin" to ByteArray(10), "app.dat" to dat)
        val info = inspector.inspect(file(ByteArray(1), zip, "r1.zip"))
        assertEquals(PackageFormat.NordicDfuZip, info.format)
        assertEquals(FirmwareDevice.Ring, info.device)
        assertEquals("14", info.version)
        assertTrue(info.headerDecoded)
        assertTrue(info.notes.any { "fw_version 14, hw_version 52" in it }, "${info.notes}")
    }

    @Test
    fun aNordicZipMissingAFileIsNotUsable() {
        val manifest = """{"manifest": {"softdevice_bootloader": {"bin_file": "sd_bl.bin", "dat_file": "sd_bl.dat"}}}"""
        val info = inspector.inspect(file(ByteArray(1), mapOf("manifest.json" to manifest.encodeToByteArray()), "r1.zip"))
        assertEquals(PackageFormat.Unknown, info.format)
        assertNull(info.device)
        assertFalse(info.headerDecoded)
        assertTrue(info.notes.any { "missing: sd_bl.bin, sd_bl.dat" in it }, "${info.notes}")
    }

    @Test
    fun aZipWithOneImageSendsThatEntry() {
        val inner = SimOtaImage.build("G2", "2.4.2.11", ByteArray(100))
        val zip = mapOf("readme.txt" to ByteArray(3), "g2.bin" to inner)
        val f = file(ByteArray(1), zip, "g2.zip")
        val info = inspector.inspect(f)
        assertEquals(PackageFormat.SimulatedG2Ota, info.format)
        assertEquals("g2.bin", info.payloadEntry)
        assertContentEquals(inner, f.payload(info))
        assertEquals(listOf("g2.bin", "readme.txt"), info.entries)
    }

    @Test
    fun aZipWithSeveralImagesAndNoManifestIsUnknown() {
        val zip = mapOf("a.bin" to ByteArray(3), "b.bin" to ByteArray(3))
        assertEquals(PackageFormat.Unknown, inspector.inspect(file(ByteArray(1), zip, "x.zip")).format)
    }
}
