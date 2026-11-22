package net.prototux.nothingeven.core.device

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** One pair of glasses. Features see this and the ports only, never wire or BLE types. */
interface GlassesDriver {
    val model: GlassesModel
    val caps: StateFlow<Capabilities>
    val status: StateFlow<GlassesStatus>
    val events: Flow<GlassesEvent>

    /** Connects to the paired addresses and keeps the link alive until cancelled. */
    suspend fun run()

    /** Null when this device or firmware lacks the port; a port is never faked. */
    fun <P : Port> port(key: PortKey<P>): P?

    /** The phone-drawn path (G2: EvenHub containers). */
    suspend fun openSurface(spec: SurfaceSpec): OpenResult
}
