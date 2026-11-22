package net.prototux.nothingeven.device.g2.firmware

import net.prototux.nothingeven.core.device.firmware.FirmwareDevice
import net.prototux.nothingeven.core.device.firmware.FirmwareFile
import net.prototux.nothingeven.core.device.firmware.FirmwareInspector
import net.prototux.nothingeven.core.device.firmware.PackageFormat
import net.prototux.nothingeven.core.device.firmware.PackageInfo

/**
 * Inspects G2 and R1 packages. A zip with `manifest.json` is a Nordic DFU package for the ring; our [SimOtaImage]
 * is a simulator image; anything else is taken as a G2 OTA image whose header is not decoded: the official
 * `BleG2OtaHeader {otaMagic1, components, otaMagic2, payloadCrc32}` (REPORT_BLE_PROTOCOL.md §13) has no known byte
 * layout, so no model, version or CRC is read from it and real flashing refuses it.
 */
class EvenPackageInspector : FirmwareInspector {
    override fun inspect(file: FirmwareFile): PackageInfo {
        val base = PackageInfo(
            name = file.name,
            sha256 = file.sha256,
            crc32 = file.crc32,
            size = file.bytes.size.toLong(),
            format = PackageFormat.Unknown,
            device = null,
            entries = file.zipEntries?.keys?.sorted().orEmpty(),
        )
        val zip = file.zipEntries ?: return image(base, file.bytes, entry = null)
        if (NordicPackage.MANIFEST in zip) return nordic(base, zip)
        val bins = zip.keys.filter { it.endsWith(".bin", ignoreCase = true) }
        val only = bins.singleOrNull() ?: return base.copy(
            notes = listOf("A zip without manifest.json and with ${bins.size} .bin files: not a package this app knows."),
        )
        return image(base, zip.getValue(only), only)
    }

    private fun image(base: PackageInfo, bytes: ByteArray, entry: String?): PackageInfo {
        val where = entry?.let { " (zip entry $it)" }.orEmpty()
        SimOtaImage.parse(bytes)?.let { h ->
            return base.copy(
                format = PackageFormat.SimulatedG2Ota,
                device = FirmwareDevice.Glasses,
                model = h.model,
                version = h.version,
                payloadEntry = entry,
                notes = listOf("Simulator image$where: our placeholder format, not Even's. It can only be sent to the simulator."),
            )
        }
        return base.copy(
            format = PackageFormat.G2Ota,
            device = FirmwareDevice.Glasses,
            payloadEntry = entry,
            notes = listOf(
                "Taken as a G2 OTA image$where. Its header layout is unknown until an official update is captured " +
                    "(C16), so model and version cannot be read and flashing real glasses is refused.",
                "First bytes: ${bytes.take(HEAD_BYTES).joinToString(" ") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }}",
            ),
        )
    }

    private fun nordic(base: PackageInfo, zip: Map<String, ByteArray>): PackageInfo {
        val parts = NordicPackage.parts(zip.getValue(NordicPackage.MANIFEST).decodeToString(), zip)
        val missing = parts.flatMap { listOfNotNull(it.binFile, it.datFile) }.filterNot { it in zip }
        val app = parts.firstOrNull { it.kind == "application" }
        val notes = buildList {
            add("Nordic Secure DFU package for the R1 ring: ${parts.joinToString { it.kind }.ifEmpty { "no known parts" }}.")
            parts.forEach { p ->
                p.init?.let { add("${p.kind}: init packet fw_version ${it.fwVersion ?: "-"}, hw_version ${it.hwVersion ?: "-"}") }
            }
            if (missing.isNotEmpty()) add("Files named in manifest.json but missing: ${missing.joinToString()}.")
            add("The ring reports its version as text (e.g. 2.2.0.0014); how it maps to fw_version is unknown (C17).")
        }
        val usable = parts.isNotEmpty() && missing.isEmpty()
        return base.copy(
            format = if (usable) PackageFormat.NordicDfuZip else PackageFormat.Unknown,
            device = if (usable) FirmwareDevice.Ring else null,
            version = app?.init?.fwVersion?.toString(),
            // Nordic's public format; the DFU library validates it again before sending.
            headerDecoded = usable,
            notes = notes,
        )
    }

    private companion object {
        const val HEAD_BYTES = 16
    }
}
