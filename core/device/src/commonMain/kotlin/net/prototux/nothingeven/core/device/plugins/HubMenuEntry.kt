package net.prototux.nothingeven.core.device.plugins

/**
 * A glasses-menu entry the phone owns, next to the built-in apps (G2: a third-party "Hub" item,
 * `PROTOCOL_NATIVE.md` §3.1). Picking it on the glasses arrives as
 * [net.prototux.nothingeven.core.device.GlassesEvent.HubAppOpened] with the same [token], and the page opened for
 * it uses that token ([net.prototux.nothingeven.core.device.SurfaceSpec.appToken]). The device shortens [name] to
 * what its menu shows.
 */
data class HubMenuEntry(val token: Int, val name: String)
