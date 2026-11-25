package net.prototux.nothingeven.core.device

import net.prototux.nothingeven.core.link.BdAddr
import kotlin.time.Instant

/** A frame nobody decodes yet, kept so it can become a test vector (stored capped by :core:data). */
class UnknownFrame(
    val at: Instant,
    val model: GlassesModel,
    val channel: Int,
    val command: Int?,
    val firmware: String?,
    val raw: ByteArray,
) {
    override fun toString(): String = "UnknownFrame($at, $model, channel=$channel, command=$command, ${raw.size} B)"
}

interface UnknownLog {
    suspend fun record(frame: UnknownFrame)
}

/** App-level pairing (fix 9): the addresses we reconnect to directly, no OS bond, no rescan. */
data class Pairing(
    val model: GlassesModel,
    val lenses: Map<Lens, BdAddr>,
    val ring: BdAddr? = null,
    val pairedAt: Instant,
)

/** Implemented in :core:data. Secrets (auth material) go in the SecretStore, not here. */
interface PairingStore {
    suspend fun load(): Pairing?
    suspend fun save(pairing: Pairing)
    suspend fun clear()
}
