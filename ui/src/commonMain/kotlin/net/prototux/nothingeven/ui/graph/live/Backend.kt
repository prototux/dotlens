package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.device.PairingStore
import net.prototux.nothingeven.core.link.BleCentral
import net.prototux.nothingeven.ui.graph.BackendMode

/** One radio the app can run on, with its own pairing (simulator addresses never mix with real ones). */
interface Backend : AutoCloseable {
    val mode: BackendMode
    val pairing: ObservablePairingStore

    /** The same central on every call once opened; throws with a readable message when unavailable. */
    fun central(): BleCentral
}

/**
 * A [PairingStore] the screens can watch. [persisted] keeps it across restarts (null: this run only);
 * [restore] reads it once at start.
 */
class ObservablePairingStore(private val persisted: PairingStore? = null, initial: Pairing? = null) : PairingStore {
    private val current = MutableStateFlow(initial)
    val state: StateFlow<Pairing?> = current.asStateFlow()

    suspend fun restore() {
        persisted?.load()?.let { current.value = it }
    }

    override suspend fun load(): Pairing? = current.value

    override suspend fun save(pairing: Pairing) {
        persisted?.save(pairing)
        current.value = pairing
    }

    override suspend fun clear() {
        persisted?.clear()
        current.value = null
    }
}
