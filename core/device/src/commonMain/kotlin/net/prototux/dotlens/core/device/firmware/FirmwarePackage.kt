package net.prototux.nothingeven.core.device.firmware

/** Which device a package updates. */
enum class FirmwareDevice { Glasses, Ring }

enum class PackageFormat {
    /** A G2 OTA image. Its `BleG2OtaHeader` layout is unknown until capture C16. */
    G2Ota,

    /** Our own placeholder image for the simulator (`:device:g2` `SimOtaImage`); never an Even file. */
    SimulatedG2Ota,

    /** A Nordic Secure DFU zip (`manifest.json` + init packet + image), the R1's format. */
    NordicDfuZip,

    Unknown,
}

/**
 * A package file as read from disk: its bytes, hashes and, for a zip, its entries. Built by `:core:data`, which
 * has the platform's digest and zip code; inspectors only look at it.
 */
class FirmwareFile(
    val name: String,
    val bytes: ByteArray,
    /** Lower-case hex. */
    val sha256: String,
    /** CRC-32 (IEEE 802.3) of [bytes]. */
    val crc32: Long,
    /** Entry name to content; null when the file is not a zip. */
    val zipEntries: Map<String, ByteArray>?,
) {
    override fun toString(): String = "FirmwareFile($name, ${bytes.size} B, sha256 ${sha256.take(12)})"
}

/**
 * What inspection found. Unknown fields stay null and are never guessed. [headerDecoded] is true only when the
 * image's header layout is known from a capture or a public format; false makes real flashing refuse.
 */
data class PackageInfo(
    val name: String,
    val sha256: String,
    val crc32: Long,
    val size: Long,
    val format: PackageFormat,
    val device: FirmwareDevice?,
    val model: String? = null,
    val version: String? = null,
    val headerDecoded: Boolean = false,
    /** The zip entry that holds the image to send; null sends the whole file. */
    val payloadEntry: String? = null,
    val entries: List<String> = emptyList(),
    /** Findings and caveats for the user, in plain words. */
    val notes: List<String> = emptyList(),
)

/** The bytes an engine sends for [info]: the payload entry of a zip, else the whole file. Null when it is missing. */
fun FirmwareFile.payload(info: PackageInfo): ByteArray? =
    info.payloadEntry?.let { zipEntries?.get(it) } ?: bytes.takeIf { info.payloadEntry == null }

/** Reads a [FirmwareFile] into [PackageInfo]; device-specific (`:device:g2` `EvenPackageInspector`). Never throws. */
fun interface FirmwareInspector {
    fun inspect(file: FirmwareFile): PackageInfo
}
