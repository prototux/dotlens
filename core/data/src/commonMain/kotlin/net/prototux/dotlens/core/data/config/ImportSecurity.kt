package net.prototux.dotlens.core.data.config

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * A key ([key] as in config.toml) the bundle sets differently from this device. [applied]: the bundle's value is
 * in use now. Server entries ([ImportSecurity.diffs]) hold hosts only, never the whole URL (a private link's path
 * is a secret).
 */
data class SecurityDiff(val key: String, val current: String, val bundled: String, val applied: Boolean)

/**
 * What a config bundle may not change silently (I71, release review). Kept from this device unless the user opts
 * in: `[even_cloud]`, `[network] cleartext_hosts` and `offline`, `[firmware] real_flash_enabled`. Never taken from
 * a bundle: `[providers] secret_moves`, which name keys of the exporting device's secret store (a crafted move
 * would copy a stored key to a provider pointing elsewhere).
 *
 * Servers do move with the bundle (D5: set up a second device), but every URL whose host the bundle adds is
 * reported: secrets are stored per provider, not per URL, so the provider's key or password goes to the new host.
 * Hosts of `http://` and `ws://` URLs are reported as [CLEARTEXT_URLS], since the app allows cleartext to them.
 */
internal object ImportSecurity {
    const val CLEARTEXT_URLS = "cleartext hosts (http:// and ws:// URLs)"
    const val SECRET_MOVES = "providers.secret_moves"

    /** [bundled] with this device's security keys, unless [replace]; secret moves are always this device's. */
    fun merge(current: AppConfig, bundled: AppConfig, replace: Boolean): AppConfig {
        val merged = mergeSettings(current, bundled, replace)
        // An export leaves the private links out (D55): that is no wish to delete this device's.
        return if (PrivateLinks.of(merged).isEmpty()) PrivateLinks.of(current).into(merged) else merged
    }

    private fun mergeSettings(current: AppConfig, bundled: AppConfig, replace: Boolean): AppConfig {
        val providers = bundled.providers.copy(secretMoves = current.providers.secretMoves)
        if (replace) return bundled.copy(providers = providers)
        return bundled.copy(
            evenCloud = current.evenCloud,
            network = current.network,
            firmware = bundled.firmware.copy(realFlashEnabled = current.firmware.realFlashEnabled),
            providers = providers,
        )
    }

    /** The security keys that differ ([replace]: whether the user opted in), then the servers the bundle adds. */
    fun diffs(current: AppConfig, bundled: AppConfig, replace: Boolean): List<SecurityDiff> = listOfNotNull(
        diff("even_cloud.enabled", current.evenCloud.enabled, bundled.evenCloud.enabled, replace),
        diff("even_cloud.features", current.evenCloud.features, bundled.evenCloud.features, replace),
        diff("network.cleartext_hosts", current.network.cleartextHosts, bundled.network.cleartextHosts, replace),
        diff("network.offline", current.network.offline, bundled.network.offline, replace),
        diff("firmware.real_flash_enabled", current.firmware.realFlashEnabled, bundled.firmware.realFlashEnabled, replace),
        diff(SECRET_MOVES, current.providers.secretMoves, bundled.providers.secretMoves, applied = false),
    ) + serverDiffs(current, bundled)

    private fun diff(key: String, current: Any, bundled: Any, applied: Boolean) =
        if (current == bundled) null else SecurityDiff(key, current.toString(), bundled.toString(), applied)

    private fun serverDiffs(current: AppConfig, bundled: AppConfig): List<SecurityDiff> {
        val before = urls(current)
        val after = urls(bundled)
        val servers = after.mapNotNull { (key, urls) ->
            val was = before[key].orEmpty().map { it.host }.toSet()
            val added = urls.map { it.host }.toSet() - was
            if (added.isEmpty()) null else SecurityDiff(key, hosts(was), hosts(added), applied = true)
        }
        val plainBefore = current.network.cleartextHosts.map { it.lowercase() }.toSet() + before.plainHosts()
        val plainAdded = after.plainHosts() - plainBefore
        val cleartext = if (plainAdded.isEmpty()) null else SecurityDiff(CLEARTEXT_URLS, hosts(plainBefore), hosts(plainAdded), applied = true)
        return servers + listOfNotNull(cleartext)
    }

    private fun hosts(set: Set<String>) = if (set.isEmpty()) "none" else set.sorted().joinToString(", ")

    private fun Map<String, List<Url>>.plainHosts(): Set<String> = values.flatten().filter { it.plain }.map { it.host }.toSet()

    private class Url(val host: String, val plain: Boolean)

    /**
     * Every URL value in [config] by its key (`llm.base_url`, `news.feeds`, `providers.<kind>.<id>.<field>`):
     * any string that starts with an http(s) or ws(s) scheme, so a new section or provider field is covered too.
     */
    private fun urls(config: AppConfig): Map<String, List<Url>> {
        val out = mutableMapOf<String, MutableList<Url>>()
        fun add(key: String, value: String) {
            url(value)?.let { out.getOrPut(key) { mutableListOf() } += it }
        }
        fun walk(key: String, e: JsonElement) {
            when (e) {
                is JsonObject -> e.forEach { (k, v) -> walk(if (key.isEmpty()) k else "$key.$k", v) }
                is JsonArray -> e.forEach { walk(key, it) }
                is JsonPrimitive -> if (e.isString) add(key, e.content)
            }
        }
        val tree = JSON.encodeToJsonElement(AppConfig.serializer(), config.copy(providers = ProvidersConfig()))
        walk("", tree)
        // `[providers] values` items are `kind.id.field=<JSON>`.
        for (item in config.providers.values) {
            val field = item.substringBefore('=')
            val value = runCatching { Json.parseToJsonElement(item.substringAfter('=')) }.getOrNull() ?: continue
            walk("providers.$field", value)
        }
        return out
    }

    private fun url(value: String): Url? {
        val u = UrlHost.of(value)?.takeIf { it.scheme in SCHEMES } ?: return null
        return Url(u.host, plain = u.scheme == "http" || u.scheme == "ws")
    }

    private val SCHEMES = setOf("http", "https", "ws", "wss")
    private val JSON = Json { encodeDefaults = true }
}
