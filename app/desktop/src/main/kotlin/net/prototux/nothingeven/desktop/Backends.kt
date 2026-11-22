package net.prototux.nothingeven.desktop

import kotlinx.coroutines.CoroutineScope
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.device.PairingStore
import net.prototux.nothingeven.core.link.BleCentral
import net.prototux.nothingeven.core.sim.GlassesSim
import net.prototux.nothingeven.core.sim.RingSim
import net.prototux.nothingeven.core.sim.SimWorld
import net.prototux.nothingeven.platform.desktop.ble.BluezCentral
import net.prototux.nothingeven.ui.graph.BackendMode
import net.prototux.nothingeven.ui.graph.live.Backend
import net.prototux.nothingeven.ui.graph.live.ObservablePairingStore
import kotlin.time.Clock

/** BlueZ on the system bus. Opened on first use and retried on the next use after a failure. */
internal class BluetoothBackend(
    saved: PairingStore? = null,
    private val open: () -> BleCentral = { BluezCentral.system() },
) : Backend {
    override val mode = BackendMode.Bluetooth
    override val pairing = ObservablePairingStore(saved)
    private var opened: BleCentral? = null

    @Synchronized
    override fun central(): BleCentral = opened ?: try {
        open().also { opened = it }
    } catch (e: Exception) {
        throw IllegalStateException("Bluetooth unavailable: ${e.message ?: e::class.simpleName}", e)
    }

    @Synchronized
    override fun close() {
        (opened as? AutoCloseable)?.close()
        opened = null
    }
}

/**
 * The :core:sim G2 + R1 in [scope], kept for the whole run: each lens serves one central, so the app keeps
 * one simulated phone. With [prePaired] the sim glasses and ring start paired; the sim pairing is never saved.
 */
internal class SimulatorBackend(scope: CoroutineScope, prePaired: Boolean, clock: Clock = Clock.System) : Backend {
    override val mode = BackendMode.Simulator

    private val world = SimWorld(scope)
    val glasses = GlassesSim(world)
    val ring = RingSim(world)
    private val phone = world.central()

    override val pairing = ObservablePairingStore(
        initial = if (!prePaired) null else Pairing(
            model = GlassesModel.G2,
            lenses = mapOf(Lens.Left to glasses.left.addr, Lens.Right to glasses.right.addr),
            ring = ring.addr,
            pairedAt = clock.now(),
        ),
    )

    override fun central(): BleCentral = phone

    // The sim's timers die with the app scope.
    override fun close() = Unit
}
