package net.prototux.nothingeven

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.device.PairingStore
import net.prototux.nothingeven.core.link.BleCentral
import net.prototux.nothingeven.core.sim.GlassesSim
import net.prototux.nothingeven.core.sim.RingSim
import net.prototux.nothingeven.core.sim.SimWorld
import net.prototux.nothingeven.platform.android.ble.AndroidBleCentral
import net.prototux.nothingeven.ui.graph.BackendMode
import net.prototux.nothingeven.ui.graph.live.Backend
import net.prototux.nothingeven.ui.graph.live.ObservablePairingStore
import kotlin.time.Clock

/** The phone's Bluetooth through the platform:android GATT layer; the pairing is saved in the app's files. */
internal class AndroidBluetoothBackend(context: Context, saved: PairingStore, log: (String) -> Unit) : Backend {
    override val mode = BackendMode.Bluetooth
    override val pairing = ObservablePairingStore(saved)
    private val central by lazy { AndroidBleCentral(context, log) }

    override fun central(): BleCentral = central

    override fun close() = Unit
}

/**
 * The :core:sim G2 + R1 in the app's process (the Devices screen's simulator toggle); never saved. Same as the
 * desktop app's, which cannot be shared without a module that sees both :ui and :core:sim.
 */
internal class AndroidSimulatorBackend(scope: CoroutineScope, clock: Clock = Clock.System) : Backend {
    override val mode = BackendMode.Simulator

    private val world = SimWorld(scope)
    private val glasses = GlassesSim(world)
    private val ring = RingSim(world)
    private val phone = world.central()

    override val pairing = ObservablePairingStore(
        initial = Pairing(
            model = GlassesModel.G2,
            lenses = mapOf(Lens.Left to glasses.left.addr, Lens.Right to glasses.right.addr),
            ring = ring.addr,
            pairedAt = clock.now(),
        ),
    )

    override fun central(): BleCentral = phone

    override fun close() = Unit
}
