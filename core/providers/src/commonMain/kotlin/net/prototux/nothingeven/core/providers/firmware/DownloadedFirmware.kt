package net.prototux.nothingeven.core.providers.firmware

import net.prototux.nothingeven.core.data.firmware.StoredPackage
import net.prototux.nothingeven.core.device.firmware.FirmwareDevice

/**
 * A package the client downloaded and stored in the app's one package store (`:core:data` `FirmwarePackages`,
 * the same store an imported file lands in), plus what Even's API said about it. [verified] records whether the
 * file matched the API's [DeviceOtaInfo.fileSign].
 */
data class DownloadedFirmware(
    val stored: StoredPackage,
    val device: FirmwareDevice,
    val version: String,
    /** The `fileSign` the API gave, if any. */
    val declaredSign: String? = null,
    val verified: Boolean = false,
    /** The source metadata, kept for display. */
    val info: DeviceOtaInfo,
) {
    /** Lower-case SHA-256 of the stored bytes (the store's id). */
    val sha256: String get() = stored.id

    val size: Long get() = stored.size
}

/**
 * The content hashes the client checks a download against. A platform implementation ([JdkFirmwareHashes])
 * wraps java.security.MessageDigest; the interface keeps the client in common.
 */
interface FirmwareHashes {
    /** Lower-case hex MD5 of [bytes]. */
    fun md5(bytes: ByteArray): String

    /** Lower-case hex SHA-256 of [bytes]. */
    fun sha256(bytes: ByteArray): String

    /**
     * Whether [bytes] matches [fileSign] the way the official app checks it (`OtaFirmwareFileValidator`):
     * an empty or non-hex [fileSign], or one whose length is neither 32 (MD5) nor 64 (SHA-256), is treated as
     * "cannot check" and returns true (skip, for compatibility — the caller still has [size] to check).
     */
    fun matchesSign(bytes: ByteArray, fileSign: String?): Boolean {
        val sign = fileSign?.trim()?.lowercase() ?: return true
        if (sign.isEmpty() || !sign.all { it in "0123456789abcdef" }) return true
        return when (sign.length) {
            32 -> md5(bytes) == sign
            64 -> sha256(bytes) == sign
            else -> true
        }
    }
}
