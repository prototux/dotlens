package net.prototux.nothingeven.core.features.plugins

import net.prototux.nothingeven.core.device.plugins.HubMenuEntry
import net.prototux.nothingeven.core.features.plugins.demo.PongPlugin

/**
 * The compile-time list of plugins (PLAN §2: no runtime loading). Each gets a glasses-menu token in list order,
 * from [TOKEN_BASE]; the menu is re-sent on every connect, so a token only has to be stable while connected.
 */
class PluginRegistry(plugins: List<GlassesPlugin>) {
    class Entry(val plugin: GlassesPlugin, val token: Int)

    val entries: List<Entry> = plugins.mapIndexed { i, p -> Entry(p, TOKEN_BASE + i) }

    init {
        val ids = plugins.map { it.id }
        require(ids.toSet().size == ids.size) { "duplicate plugin ids: $ids" }
        ids.forEach { require(ID.matches(it)) { "plugin id '$it' must be lower-case letters, digits, '-' or '_'" } }
        require(plugins.size <= MAX_PLUGINS) { "${plugins.size} plugins, at most $MAX_PLUGINS tokens are reserved" }
    }

    fun byId(id: String): Entry? = entries.firstOrNull { it.plugin.id == id }

    fun byToken(token: Int): Entry? = entries.firstOrNull { it.token == token }

    /** Entries for the glasses menu, next to the built-in apps ([net.prototux.nothingeven.core.device.MenuPort]). */
    fun menuEntries(): List<HubMenuEntry> = entries.map { HubMenuEntry(it.token, it.plugin.name) }

    companion object {
        /**
         * Our tokens: 10500..10539, inside the 10029..10539 range another implementation uses for third-party
         * entries (`PROTOCOL_NATIVE.md` §3.1) and clear of the store apps' tokens seen in captures (§4.1). Whether
         * the firmware checks the range or the token is unverified on hardware.
         */
        const val TOKEN_BASE = 10500
        const val MAX_PLUGINS = 40

        private val ID = Regex("[a-z0-9_-]+")

        /** The plugins this build ships. Each instance keeps its state, so the app graph builds this once. */
        fun builtIn(): PluginRegistry = PluginRegistry(listOf(PongPlugin()))
    }
}
