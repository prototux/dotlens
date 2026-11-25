package net.prototux.nothingeven.core.device

import net.prototux.nothingeven.core.device.plugins.HubMenuEntry

/** The firmware's built-in launcher entries (`PROTOCOL_NATIVE.md` §3.2), device-neutral. */
enum class NativeApp {
    Dashboard, Notifications, Translate, Teleprompt, EvenAi, Navigate, Conversate, Terminal,

    /** A toggle entry, not an app (G2: SID 266). */
    SilentMode,
}

/**
 * The glasses' app menu. A built-in entry is its app id and nothing else: the firmware draws its own name and
 * icon, and a name or icon on a built-in entry makes the G2 launcher show blank `---` entries (evenapp v1
 * README, `PROTOCOL_NATIVE.md` §3.2 LIVE).
 */
interface MenuPort : Port {
    /** Replaces the whole menu, in order. The device tops up or cuts the list to its own size limits. */
    suspend fun setMenu(apps: List<NativeApp>): PortResult

    /**
     * Like [setMenu], plus phone-owned entries after the built-ins (our plugins). The device keeps its own size
     * limits and cuts built-ins first, never [hub] entries, unless they alone exceed them.
     */
    suspend fun setMenu(apps: List<NativeApp>, hub: List<HubMenuEntry>): PortResult =
        if (hub.isEmpty()) setMenu(apps) else PortResult.Unsupported

    companion object Key : PortKey<MenuPort>("menu")
}
