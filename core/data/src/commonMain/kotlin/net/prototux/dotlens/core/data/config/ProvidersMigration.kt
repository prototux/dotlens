package net.prototux.nothingeven.core.data.config

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import net.prototux.nothingeven.core.data.SecretKeys

/**
 * Schema 2 -> 3 (decision D44, completing D41): servers and accounts live only in `[providers]`.
 *
 * - CalDAV: the Calendar provider's account (`calendar.caldav.url`, `username`, its password), `[notes]` and
 *   `[quicklist]` (`caldav_url`, `caldav_username`, their passwords) become `caldav_account` providers. Sources on
 *   the same server (scheme, host, port) with the same user name share one account; the first source's URL is the
 *   account URL. Each app keeps its own collection URL (`caldav_url`, `calendar.caldav.url`) and names its account
 *   (`caldav_account`, `calendar.caldav.account`). Passwords cannot move here (the store is suspending): each
 *   becomes a `[providers] secret_moves` entry that [SecretMoves] copies at start.
 * - Navigate: `[navigation] geocoder_url`, `router`, `router_url`, `user_agent`, `tile_url`, `tile_attribution`,
 *   `osm_fallback`, `osm_tiles_per_minute` become the `geocoder.nominatim`, `router.<osrm|valhalla>` and
 *   `map_tiles.raster` values and the `router` pick. Empty and default values are not written.
 *
 * `[terminal]` is not moved: it already is the typed home of the `terminal.even_terminal` provider (as `[llm]` is
 * the OpenAI-compatible LLM's, I47/D38), and its token already lives under the provider's secret key.
 */
object ProvidersMigration {
    const val ACCOUNT_KIND = "caldav_account"
    const val ACCOUNT_FACTORY = "caldav"
    const val CALENDAR_KIND = "calendar"
    const val CALENDAR_CALDAV = "caldav"
    const val GEOCODER_KIND = "geocoder"
    const val GEOCODER_ID = "nominatim"
    const val ROUTER_KIND = "router"
    const val DEFAULT_ROUTER = "osrm"
    const val TILES_KIND = "map_tiles"
    const val TILES_ID = "raster"

    /** Schema 2's `[navigation] osm_tiles_per_minute` default. */
    private const val OSM_PER_MINUTE = 30

    internal fun from2(c: AppConfig): AppConfig {
        val values = ValueTable(c.providers.values)
        val moves = c.providers.secretMoves.toMutableList()
        val accounts = Accounts(values, moves)

        val calendarUrl = values.text(CALENDAR_KIND, CALENDAR_CALDAV, "url").orEmpty()
        val calendarUser = values.remove(CALENDAR_KIND, CALENDAR_CALDAV, "username")
        accounts.of(calendarUrl, calendarUser, SecretKeys.provider(CALENDAR_KIND, CALENDAR_CALDAV, "password"))
            ?.let { values.put(CALENDAR_KIND, CALENDAR_CALDAV, "account", JsonPrimitive(it)) }
        val notesAccount = accounts.of(c.notes.caldavUrl, c.notes.legacyCaldavUsername, NotesConfig.CALDAV_PASSWORD)
        val tasksAccount = accounts.of(c.quicklist.caldavUrl, c.quicklist.legacyCaldavUsername, QuickListConfig.CALDAV_PASSWORD)

        val selected = c.providers.selected.toMutableList()
        moveNavigation(c.navigation, values, selected)

        return c.copy(
            notes = c.notes.copy(caldavAccount = notesAccount ?: c.notes.caldavAccount, legacyCaldavUsername = null),
            quicklist = c.quicklist.copy(caldavAccount = tasksAccount ?: c.quicklist.caldavAccount, legacyCaldavUsername = null),
            navigation = c.navigation.copy(
                legacyGeocoderUrl = null, legacyRouter = null, legacyRouterUrl = null, legacyUserAgent = null,
                legacyTileUrl = null, legacyTileAttribution = null, legacyOsmFallback = null, legacyOsmTilesPerMinute = null,
            ),
            providers = ProvidersConfig(selected = selected.sorted(), values = values.entries(), secretMoves = moves),
        )
    }

    private fun moveNavigation(n: NavigationConfig, values: ValueTable, selected: MutableList<String>) {
        val router = n.legacyRouter?.trim()?.ifEmpty { null } ?: DEFAULT_ROUTER
        if (router != DEFAULT_ROUTER && selected.none { it.startsWith("$ROUTER_KIND=") }) selected += "$ROUTER_KIND=$router"
        fun text(kind: String, id: String, key: String, value: String?) {
            value?.trim()?.takeIf { it.isNotEmpty() }?.let { values.put(kind, id, key, JsonPrimitive(it)) }
        }
        text(GEOCODER_KIND, GEOCODER_ID, "base_url", n.legacyGeocoderUrl)
        text(ROUTER_KIND, router, "base_url", n.legacyRouterUrl)
        listOf(GEOCODER_KIND to GEOCODER_ID, ROUTER_KIND to router, TILES_KIND to TILES_ID).forEach { (kind, id) ->
            text(kind, id, "user_agent", n.legacyUserAgent)
        }
        text(TILES_KIND, TILES_ID, "url", n.legacyTileUrl)
        text(TILES_KIND, TILES_ID, "attribution", n.legacyTileAttribution)
        if (n.legacyOsmFallback == false) values.put(TILES_KIND, TILES_ID, "osm_fallback", JsonPrimitive(false))
        n.legacyOsmTilesPerMinute?.takeIf { it != OSM_PER_MINUTE }?.let { values.put(TILES_KIND, TILES_ID, "osm_per_minute", JsonPrimitive(it)) }
    }

    /** The CalDAV accounts made so far, by (server, user). */
    private class Accounts(private val values: ValueTable, private val moves: MutableList<String>) {
        private val byLogin = mutableMapOf<Pair<String, String>, String>()

        /** The account [url] and [user] sign in with (made on first use), or null when neither is set. */
        fun of(url: String, user: String?, secret: String): String? {
            val u = url.trim()
            val name = user?.trim().orEmpty()
            if (u.isEmpty() && name.isEmpty()) return null
            val id = byLogin.getOrPut(origin(u) to name) {
                newId().also { id ->
                    if (u.isNotEmpty()) values.put(ACCOUNT_KIND, id, "url", JsonPrimitive(u))
                    if (name.isNotEmpty()) values.put(ACCOUNT_KIND, id, "username", JsonPrimitive(name))
                }
            }
            moves += "$secret=${SecretKeys.provider(ACCOUNT_KIND, id, "password")}"
            return id
        }

        private fun newId(): String =
            generateSequence(1) { it + 1 }.map { if (it == 1) ACCOUNT_FACTORY else "$ACCOUNT_FACTORY-$it" }
                .first { id -> id !in byLogin.values && !values.hasInstance(ACCOUNT_KIND, id) }

        /** `https://Cloud.Example:443/remote.php/...` -> `https://cloud.example:443`. */
        private fun origin(url: String): String {
            val scheme = url.substringBefore("://", "")
            val rest = url.substringAfter("://")
            return "${scheme.lowercase()}://${rest.substringBefore('/').substringBefore('?').lowercase()}"
        }
    }

    /** `[providers] values` as an ordered table of `kind.id.key` -> JSON text. */
    private class ValueTable(entries: List<String>) {
        private val table = LinkedHashMap<String, String>()

        init {
            for (e in entries) {
                val (path, json) = e.split('=', limit = 2).takeIf { it.size == 2 } ?: continue
                table[path] = json
            }
        }

        fun text(kind: String, id: String, key: String): String? = table["$kind.$id.$key"]?.let(::decodeText)

        /** Removes the entry and returns its text value (null when absent or not a string). */
        fun remove(kind: String, id: String, key: String): String? = table.remove("$kind.$id.$key")?.let(::decodeText)

        fun put(kind: String, id: String, key: String, value: JsonPrimitive) {
            table["$kind.$id.$key"] = value.toString()
        }

        fun hasInstance(kind: String, id: String): Boolean = table.keys.any { it.startsWith("$kind.$id.") }

        fun entries(): List<String> = table.map { (path, json) -> "$path=$json" }.sorted()

        private fun decodeText(json: String): String? =
            runCatching { Json.parseToJsonElement(json) }.getOrNull()?.let { it as? JsonPrimitive }?.takeIf { it.isString }?.content
    }
}
