package net.prototux.nothingeven.core.data.firmware

import net.prototux.nothingeven.core.device.firmware.FirmwareFile
import kotlin.time.Instant

/** A package the user imported, kept in the app's storage under its SHA-256. */
data class StoredPackage(
    /** Lower-case hex SHA-256 of the file; also its name on disk. */
    val id: String,
    /** The name the file had when it was imported. */
    val name: String,
    val size: Long,
    val importedAt: Instant,
)

/**
 * Imported firmware packages (always from a local file; downloads from Even's servers come later, D16/D35). The
 * same bytes imported twice are one package.
 */
interface FirmwarePackages {
    /** Copies [bytes] into storage. Throws [FirmwareImportException] when they are too large or cannot be stored. */
    suspend fun add(name: String, bytes: ByteArray): StoredPackage

    /** Newest first. */
    suspend fun list(): List<StoredPackage>

    /** Null when [id] is not stored. Throws [FirmwareImportException] when the stored file is unreadable. */
    suspend fun read(id: String): FirmwareFile?

    suspend fun delete(id: String)
}

class FirmwareImportException(message: String, cause: Throwable? = null) : Exception(message, cause)
