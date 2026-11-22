package net.prototux.nothingeven.core.data.firmware

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.prototux.nothingeven.core.data.writeAtomically
import net.prototux.nothingeven.core.device.firmware.FirmwareFile
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * [FirmwarePackages] in a directory: `<sha256>.pkg` holds the bytes, `<sha256>.json` the original name and import
 * time; both written atomically. [read] checks the bytes still hash to their name, so a file changed on disk is
 * never flashed.
 */
class FileFirmwarePackages(
    private val dir: Path,
    private val clock: Clock = Clock.System,
    private val log: (String) -> Unit = {},
) : FirmwarePackages {
    private val mutex = Mutex()

    @Serializable
    private class Meta(val name: String, val size: Long, val importedAt: String)

    /** Reads [file] (at most [FirmwareFiles.MAX_SIZE]) and imports it under its own name. */
    suspend fun addFile(file: Path): StoredPackage {
        val bytes = withContext(Dispatchers.IO) {
            try {
                if (Files.size(file) > FirmwareFiles.MAX_SIZE) throw FirmwareImportException("$file is larger than ${FirmwareFiles.MAX_SIZE / MB} MB")
                Files.readAllBytes(file)
            } catch (e: IOException) {
                throw FirmwareImportException("cannot read $file: ${e.message}", e)
            }
        }
        return add(file.name, bytes)
    }

    override suspend fun add(name: String, bytes: ByteArray): StoredPackage {
        if (bytes.size > FirmwareFiles.MAX_SIZE) throw FirmwareImportException("$name is larger than ${FirmwareFiles.MAX_SIZE / MB} MB")
        if (bytes.isEmpty()) throw FirmwareImportException("$name is empty")
        val id = FirmwareFiles.sha256(bytes)
        return mutex.withLock {
            withContext(Dispatchers.IO) {
                meta(id)?.let { return@withContext it }
                val stored = StoredPackage(id, name, bytes.size.toLong(), clock.now())
                try {
                    writeAtomically(dir.resolve("$id.$PKG"), bytes)
                    val meta = Meta(name, stored.size, stored.importedAt.toString())
                    writeAtomically(dir.resolve("$id.$META"), json.encodeToString(Meta.serializer(), meta).encodeToByteArray())
                } catch (e: IOException) {
                    throw FirmwareImportException("cannot store $name: ${e.message}", e)
                }
                stored
            }
        }
    }

    override suspend fun list(): List<StoredPackage> = mutex.withLock {
        withContext(Dispatchers.IO) {
            if (!Files.isDirectory(dir)) return@withContext emptyList()
            dir.listDirectoryEntries("*.$META").mapNotNull { meta(it.name.removeSuffix(".$META")) }
                .sortedByDescending { it.importedAt }
        }
    }

    override suspend fun read(id: String): FirmwareFile? {
        if (!ID.matches(id)) return null
        return mutex.withLock {
            withContext(Dispatchers.IO) {
                val m = meta(id) ?: return@withContext null
                val bytes = try {
                    Files.readAllBytes(dir.resolve("$id.$PKG"))
                } catch (e: NoSuchFileException) {
                    return@withContext null
                } catch (e: IOException) {
                    throw FirmwareImportException("cannot read package $id: ${e.message}", e)
                }
                val file = FirmwareFiles.of(m.name, bytes)
                if (file.sha256 != id) throw FirmwareImportException("package ${m.name} changed on disk since it was imported")
                file
            }
        }
    }

    override suspend fun delete(id: String) {
        if (!ID.matches(id)) return
        mutex.withLock {
            withContext(Dispatchers.IO) {
                Files.deleteIfExists(dir.resolve("$id.$PKG"))
                Files.deleteIfExists(dir.resolve("$id.$META"))
            }
        }
    }

    /** Null when absent or unreadable (reported through [log]). */
    private fun meta(id: String): StoredPackage? {
        val file = dir.resolve("$id.$META")
        if (!Files.exists(file)) return null
        return try {
            val m = json.decodeFromString(Meta.serializer(), Files.readAllBytes(file).decodeToString())
            StoredPackage(id, m.name, m.size, Instant.parse(m.importedAt))
        } catch (e: IOException) {
            log("$file: unreadable (${e.message}), ignored")
            null
        } catch (e: IllegalArgumentException) {
            log("$file: not a package record (${e.message}), ignored")
            null
        }
    }

    private companion object {
        const val PKG = "pkg"
        const val META = "json"
        const val MB = 1024 * 1024
        val ID = Regex("[0-9a-f]{64}")
        val json = Json { ignoreUnknownKeys = true }
    }
}
