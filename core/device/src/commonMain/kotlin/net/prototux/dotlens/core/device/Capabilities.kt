package net.prototux.dotlens.core.device

import net.prototux.dotlens.core.link.LinkState

/** What the connected glasses can do: model, firmware per lens (from device info) and probed ports. */
data class Capabilities(
    val model: GlassesModel,
    val firmware: Map<Lens, String> = emptyMap(),
    val ports: Set<PortKey<*>> = emptySet(),
    /** True when [GlassesDriver.openSurface] can succeed (G2: EvenHub containers). */
    val surfaces: Boolean = false,
    /** The lenses that must be linked before anything can be shown: the G2's right lens, both arms of the G1. */
    val primary: Set<Lens> = setOf(Lens.Right),
) {
    fun supports(key: PortKey<*>): Boolean = key in ports
}

/** Per-lens values are absent when unknown, never guessed. */
data class GlassesStatus(
    val links: Map<Lens, LinkState> = emptyMap(),
    val battery: Map<Lens, Int> = emptyMap(),
    val charging: Boolean? = null,
    val wearing: Boolean? = null,
    val inCase: Boolean? = null,
    val caseBattery: Int? = null,
    val firmware: Map<Lens, String> = emptyMap(),
)
