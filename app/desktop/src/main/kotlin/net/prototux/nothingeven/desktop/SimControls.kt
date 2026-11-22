package net.prototux.nothingeven.desktop

import net.prototux.nothingeven.core.device.ForwardedInput
import net.prototux.nothingeven.core.device.InputSource
import net.prototux.nothingeven.ui.graph.BackendMode
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.SimulatorControls

/** [SimulatorControls] on the desktop's [SimulatorBackend]; refused while the app runs on Bluetooth. */
internal class SimControls(private val sim: SimulatorBackend, private val mode: () -> BackendMode) : SimulatorControls {
    override suspend fun input(event: ForwardedInput, source: InputSource?): Outcome = act {
        delivered(sim.glasses.input(event, source), "no Hub page is up, so the glasses keep the gesture (as the firmware does)")
    }

    override suspend fun setWorn(worn: Boolean): Outcome = act {
        delivered(sim.glasses.setWorn(worn), "no app connected to the right lens")
    }

    override suspend fun setGlassesBattery(level: Int): Outcome = act {
        delivered(sim.glasses.setBattery(level), "no app connected to the right lens")
    }

    override suspend fun setRingBattery(level: Int): Outcome = act {
        sim.ring.setBattery(level)
        Outcome.Ok("Ring battery $level %")
    }

    override suspend fun wakeRing(): Outcome = act {
        sim.ring.motion()
        Outcome.Ok("Ring moved")
    }

    private suspend fun act(block: suspend () -> Outcome): Outcome =
        if (mode() != BackendMode.Simulator) Outcome.Unsupported("switch to the simulator in Devices first") else block()

    private fun delivered(ok: Boolean, why: String): Outcome = if (ok) Outcome.Ok("Delivered") else Outcome.Failed("Not delivered: $why")
}
