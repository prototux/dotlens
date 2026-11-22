package net.prototux.nothingeven.core.data

import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.device.PairingStore
import net.prototux.nothingeven.core.link.BdAddr

/**
 * [PairingStore] in a small JSON file (`pairing.json`), written atomically. A file that cannot be read
 * as a pairing loads as null (the app pairs again) and is reported through [log]; [save] replaces it.
 * Moves to the SQLDelight `pairing` table in P4 (decision D7).
 */
class FilePairingStore(
    private val file: Path,
    private val log: (String) -> Unit = {},
) : PairingStore {
    private val mutex = Mutex()

    override suspend fun load(): Pairing? = mutex.withLock {
        withContext(Dispatchers.IO) {
            val text = try {
                Files.readAllBytes(file).decodeToString()
            } catch (e: NoSuchFileException) {
                return@withContext null
            } catch (e: IOException) {
                log("$file: unreadable (${e.message}), ignored")
                return@withContext null
            }
            decode(text)
        }
    }

    /** Throws [IOException] when the file cannot be written; the previous pairing is then unchanged. */
    override suspend fun save(pairing: Pairing) {
        val bytes = json.encodeToString(PairingFile.serializer(), pairing.toFile()).encodeToByteArray()
        mutex.withLock { withContext(Dispatchers.IO) { writeAtomically(file, bytes) } }
    }

    override suspend fun clear() {
        mutex.withLock { withContext(Dispatchers.IO) { Files.deleteIfExists(file) } }
    }

    private fun decode(text: String): Pairing? {
        val stored = try {
            json.decodeFromString(PairingFile.serializer(), text)
        } catch (e: IllegalArgumentException) {
            log("$file: not a pairing file (${e.message}), ignored")
            return null
        }
        return stored.toPairing() ?: null.also { log("$file: invalid pairing $stored, ignored") }
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    }
}

@Serializable
private data class PairingFile(
    val version: Int = 1,
    val model: String,
    /** Lens name (`Left`, `Right`) to address. */
    val lenses: Map<String, String>,
    val ring: String? = null,
    @SerialName("paired_at") val pairedAt: String,
)

private fun Pairing.toFile() = PairingFile(
    model = model.name,
    lenses = lenses.entries.associate { (lens, addr) -> lens.name to addr.value },
    ring = ring?.value,
    pairedAt = pairedAt.toString(),
)

private fun PairingFile.toPairing(): Pairing? {
    val glasses = GlassesModel.entries.firstOrNull { it.name == model } ?: return null
    val addresses = lenses.entries.associate { (name, addr) ->
        (Lens.entries.firstOrNull { it.name == name } ?: return null) to (BdAddr.parse(addr) ?: return null)
    }
    val ringAddress = ring?.let { BdAddr.parse(it) ?: return null }
    val at = try {
        Instant.parse(pairedAt)
    } catch (e: IllegalArgumentException) {
        return null
    }
    return Pairing(glasses, addresses, ringAddress, at)
}
