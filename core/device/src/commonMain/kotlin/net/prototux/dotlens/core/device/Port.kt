package net.prototux.nothingeven.core.device

/** A capability a feature can use on any glasses that implement it. */
interface Port

/**
 * Typed key for [GlassesDriver.port]. Each port interface's companion object is its key, so features
 * write `driver.port(TextPort)`. Keys compare by identity.
 */
abstract class PortKey<P : Port>(val name: String) {
    override fun toString(): String = "PortKey($name)"
}
