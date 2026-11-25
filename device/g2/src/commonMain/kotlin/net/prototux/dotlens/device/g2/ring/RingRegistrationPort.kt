package net.prototux.dotlens.device.g2.ring

import net.prototux.dotlens.core.device.Port
import net.prototux.dotlens.core.device.PortKey
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.link.BdAddr

/**
 * The glasses side of ring input: a ring the glasses were never told about does nothing (`RING.md`).
 * [net.prototux.dotlens.core.device.RingDriver.registerWith] finds it through `glasses.port(RingRegistrationPort)`.
 */
interface RingRegistrationPort : Port {
    /**
     * Tells the glasses to accept [ring]'s input now and remembers it, so the glasses driver sends it again on
     * every init and revive. It is remembered even when this call fails (glasses not connected yet).
     */
    suspend fun register(ring: BdAddr): PortResult

    companion object Key : PortKey<RingRegistrationPort>("ring_registration")
}
