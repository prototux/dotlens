package net.prototux.nothingeven.core.sim.ring

import net.prototux.nothingeven.core.sim.SimGattLink
import net.prototux.nothingeven.core.sim.SimRead
import net.prototux.nothingeven.device.g2.ring.GattRead

/** [GattRead] over the sim-only [SimGattLink.read], for running the R1 driver against the sim. */
val simGattRead: GattRead = { link, ch -> ((link as? SimGattLink)?.read(ch) as? SimRead.Value)?.bytes }
