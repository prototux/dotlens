package net.prototux.nothingeven.core.providers.firmware

import net.prototux.nothingeven.core.data.firmware.StoredPackage
import net.prototux.nothingeven.core.device.firmware.FirmwareDevice

/**
 * A package the client downloaded and stored in the app's one package store (`:core:data` `FirmwarePackages`,
 * the same store an imported file lands in), plus what Even's API said about it. [sign] records how the file was
 * compared with the API's [DeviceOtaInfo.fileSign]: a package is [verified] only when a hash was compared.
 */
data class DownloadedFirmware(
    val stored: StoredPackage,
    val device: FirmwareDevice,
    val version: String,
    /** The `fileSign` the API gave, if any. */
    val declaredSign: String? = null,
    /** [SignCheck.Matched], or [SignCheck.Skipped] when only the size could be checked (never Mismatched). */
    val sign: SignCheck,
    /** The source metadata, kept for display. */
    val info: DeviceOtaInfo,
) {
    /** Lower-case SHA-256 of the stored bytes (the store's id). */
    val sha256: String get() = stored.id

    val size: Long get() = stored.size

    /** True only when the file's hash was compared with Even's and matched; a skipped check is not a pass. */
    val verified: Boolean get() = sign is SignCheck.Matched

    /** Why the file was not compared with Even's hash (only its size was), or null when [verified]. */
    val unverified: String? get() = (sign as? SignCheck.Skipped)?.why
}

/** What comparing a download with the API's `fileSign` found. */
sealed interface SignCheck {
    /** The file's [algorithm] (MD5 or SHA-256) hash equals the API's. */
    data class Matched(val algorithm: String) : SignCheck

    data object Mismatched : SignCheck

    /** Nothing was compared: [why] says, in plain words, what the API gave instead of a usable hash. */
    data class Skipped(val why: String) : SignCheck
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
     * Compares [bytes] with [fileSign] the way the official app does (`OtaFirmwareFileValidator`): trimmed and
     * case-insensitive, 32 hex characters is MD5, 64 is SHA-256. An absent, empty or non-hex [fileSign], or one of
     * another length, cannot be compared: [SignCheck.Skipped], which the caller must not count as a match (the app
     * skips it "for compatibility"; the client keeps such a file only when its size was checked).
     */
    fun checkSign(bytes: ByteArray, fileSign: String?): SignCheck {
        val sign = fileSign?.trim()?.lowercase()
        return when {
            sign.isNullOrEmpty() -> SignCheck.Skipped("Even gave no hash for the file")
            !sign.all { it in HEX } -> SignCheck.Skipped("Even's hash for the file is not hexadecimal")
            sign.length == 32 -> if (md5(bytes) == sign) SignCheck.Matched("MD5") else SignCheck.Mismatched
            sign.length == 64 -> if (sha256(bytes) == sign) SignCheck.Matched("SHA-256") else SignCheck.Mismatched
            else -> SignCheck.Skipped("Even's hash for the file has ${sign.length} characters, not 32 or 64")
        }
    }
}

private const val HEX = "0123456789abcdef"
