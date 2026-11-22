package net.prototux.nothingeven.ui.graph.live

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.doubleOrNull
import net.prototux.nothingeven.core.data.config.AppConfig
import net.prototux.nothingeven.core.data.config.EndpointConfig
import net.prototux.nothingeven.core.data.config.EvenAiConfig
import net.prototux.nothingeven.core.providers.nav.GeocoderProvider
import net.prototux.nothingeven.core.providers.nav.MapTileProvider
import net.prototux.nothingeven.core.providers.nav.MapTilesFactory
import net.prototux.nothingeven.core.providers.nav.NavServers
import net.prototux.nothingeven.core.providers.nav.NominatimFactory
import net.prototux.nothingeven.core.providers.nav.OsrmFactory
import net.prototux.nothingeven.core.providers.nav.RouterProvider
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.ui.model.AssistantBackendId
import net.prototux.nothingeven.ui.model.EvenAiSettings
import net.prototux.nothingeven.ui.model.ProviderRef
import net.prototux.nothingeven.ui.model.ProviderSettings
import net.prototux.nothingeven.ui.model.SuggestionSource

// The Providers and Even AI screens <-> config.toml (D25). A provider field with a typed home ([llm] base_url,
// [lapin] url, ...) lives there, so v1 imports and hand edits keep working; every other field goes to
// `[providers] values` as `kind.id.key=<json>`. Secrets never pass through here.

/** A provider field stored in a typed config section. */
private class TypedField(
    val ref: ProviderRef,
    val key: String,
    val get: (AppConfig) -> SettingValue?,
    val set: (AppConfig, SettingValue?) -> AppConfig,
)

private fun text(v: String): SettingValue? = v.takeIf { it.isNotEmpty() }?.let(SettingValue::Text)

private fun SettingValue?.textOr(): String = (this as? SettingValue.Text)?.value?.trim().orEmpty()

private fun SettingValue?.flagOr(default: Boolean): Boolean = (this as? SettingValue.Flag)?.value ?: default

private fun endpointFields(
    kind: String,
    id: String,
    urlKey: String,
    get: (AppConfig) -> EndpointConfig,
    put: AppConfig.(EndpointConfig) -> AppConfig,
) = listOf(
    TypedField(ProviderRef(kind, id), urlKey, { text(get(it).baseUrl) }) { c, v -> c.put(get(c).copy(baseUrl = v.textOr())) },
    TypedField(ProviderRef(kind, id), "model", { text(get(it).model) }) { c, v -> c.put(get(c).copy(model = v.textOr())) },
)

private val TYPED: List<TypedField> =
    endpointFields("llm", "openai", "base_url", { it.llm }) { copy(llm = it) } +
        endpointFields("stt", "openai", "base_url", { it.stt }) { copy(stt = it) } +
        endpointFields("tts", "openai", "base_url", { it.tts }) { copy(tts = it) } +
        endpointFields("translate", "libretranslate", "base_url", { it.translate }) { copy(translate = it) }.take(1) +
        listOf(
            TypedField(ProviderRef("search", "searxng"), "url", { text(it.search.baseUrl) }) { c, v ->
                c.copy(search = c.search.copy(baseUrl = v.textOr()))
            },
            TypedField(ProviderRef("search", "openserp"), "url", { text(it.search.openserpUrl) }) { c, v ->
                c.copy(search = c.search.copy(openserpUrl = v.textOr()))
            },
            TypedField(ProviderRef("search", "openserp"), "engine", { text(it.search.openserpEngine) }) { c, v ->
                c.copy(search = c.search.copy(openserpEngine = v.textOr().ifEmpty { "google" }))
            },
            // The pairing URL's ?token= never reaches config.toml (it is the secret `providers.terminal.even_terminal.token`).
            TypedField(ProviderRef("terminal", "even_terminal"), "url", { text(it.terminal.url) }) { c, v ->
                c.copy(terminal = c.terminal.copy(url = v.textOr().substringBefore('?')))
            },
            TypedField(ProviderRef("terminal", "even_terminal"), "default_provider", { text(it.terminal.defaultProvider) }) { c, v ->
                c.copy(terminal = c.terminal.copy(defaultProvider = v.textOr().ifEmpty { "claude" }))
            },
            TypedField(ProviderRef("terminal", "even_terminal"), "name", { text(it.terminal.name) }) { c, v ->
                c.copy(terminal = c.terminal.copy(name = v.textOr()))
            },
            TypedField(ProviderRef("stocks", "stocks_proxy"), "proxy_url", { text(it.stocks.proxyUrl) }) { c, v ->
                c.copy(stocks = c.stocks.copy(proxyUrl = v.textOr()))
            },
            TypedField(ProviderRef("assistant", "lapin"), "url", { text(it.lapin.url) }) { c, v -> c.copy(lapin = c.lapin.copy(url = v.textOr())) },
            TypedField(ProviderRef("assistant", "lapin"), "name", { text(it.lapin.name) }) { c, v ->
                c.copy(lapin = c.lapin.copy(name = v.textOr().ifEmpty { "Even G2" }))
            },
            TypedField(ProviderRef("assistant", "lapin"), "play_replies", { SettingValue.Flag(it.lapin.playReplies) }) { c, v ->
                c.copy(lapin = c.lapin.copy(playReplies = v.flagOr(false)))
            },
            TypedField(ProviderRef("assistant", "lapin"), "tools", { SettingValue.Flag(it.lapin.tools) }) { c, v ->
                c.copy(lapin = c.lapin.copy(tools = v.flagOr(true)))
            },
        )

private const val SEARCH_KIND = "search"

private val TYPED_KEYS: Set<Pair<ProviderRef, String>> = TYPED.mapTo(mutableSetOf()) { it.ref to it.key }

/** What the Providers screen shows of [this] config. */
internal fun AppConfig.providerSettings(): ProviderSettings {
    val values = mutableMapOf<ProviderRef, MutableMap<String, SettingValue>>()
    for (entry in providers.values) {
        val (path, json) = entry.split('=', limit = 2).takeIf { it.size == 2 } ?: continue
        val parts = path.split('.')
        if (parts.size != 3) continue
        val ref = ProviderRef(parts[0], parts[1])
        if (ref to parts[2] in TYPED_KEYS) continue
        decodeValue(json)?.let { values.getOrPut(ref) { mutableMapOf() }[parts[2]] = it }
    }
    for (f in TYPED) f.get(this)?.let { values.getOrPut(f.ref) { mutableMapOf() }[f.key] = it }
    val selected = providers.selected.mapNotNull { e -> e.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap() +
        // `[search] provider` (D31) is the typed home of the search pick.
        (SEARCH_KIND to search.provider)
    return ProviderSettings(selected, values.mapValues { it.value.toMap() })
}

/** [this] config with the Providers screen's [p] written over it. */
internal fun AppConfig.withProviders(p: ProviderSettings): AppConfig {
    var c = this
    for (f in TYPED) c = f.set(c, p.values(f.ref)[f.key])
    val extra = p.values.flatMap { (ref, fields) ->
        fields.filterKeys { ref to it !in TYPED_KEYS }.mapNotNull { (key, v) -> encodeValue(v)?.let { "${ref.kind}.${ref.id}.$key=$it" } }
    }.sorted()
    val search = p.selected[SEARCH_KIND]?.let { c.search.copy(provider = it) } ?: c.search
    val selected = p.selected.filterKeys { it != SEARCH_KIND }.map { (k, id) -> "$k=$id" }.sorted()
    // The pending secret moves are not the screen's: they stay until the app graph has copied the secrets.
    return c.copy(search = search, providers = c.providers.copy(selected = selected, values = extra))
}

/** One saved provider field (typed home or `[providers] values`); null when unset. */
internal fun AppConfig.providerValue(ref: ProviderRef, key: String): SettingValue? = providerSettings().values(ref)[key]

/** [this] config with one provider field set, or removed when [value] is null or blank text. */
internal fun AppConfig.withProviderValue(ref: ProviderRef, key: String, value: SettingValue?): AppConfig {
    val p = providerSettings()
    val keep = value?.takeUnless { it is SettingValue.Text && it.value.isBlank() }
    val fields = if (keep == null) p.values(ref) - key else p.values(ref) + (key to keep)
    return withProviders(p.withValues(ref, fields))
}

/** [this] config with [id] picked for [kind]. */
internal fun AppConfig.withProviderPick(kind: String, id: String): AppConfig = withProviders(providerSettings().withSelected(kind, id))

internal val GEOCODER_REF = ProviderRef(GeocoderProvider.name, NominatimFactory.id)
internal val TILES_REF = ProviderRef(MapTileProvider.name, MapTilesFactory.ID)

/** The router the Providers screen picked (`osrm` when none). */
internal fun AppConfig.routerId(): String = providerSettings().selected[RouterProvider.name] ?: OsrmFactory.id

/** Navigate's servers as Providers holds them (D44). */
internal fun AppConfig.navServers(): NavServers {
    val p = providerSettings()
    val router = p.selected[RouterProvider.name] ?: OsrmFactory.id
    return NavServers(p.values(GEOCODER_REF), router, p.values(ProviderRef(RouterProvider.name, router)), p.values(TILES_REF))
}

/** The values the user typed into provider fields that are URLs, for the cleartext allow-list (D9). */
internal fun AppConfig.providerUrls(): List<String> = providerSettings().urls()

internal fun AppConfig.evenAiSettings(): EvenAiSettings = EvenAiSettings(
    backend = AssistantBackendId.entries.firstOrNull { it.configName() == evenAi.backend } ?: AssistantBackendId.Pipeline,
    suggestionSources = evenAi.suggestionSources.mapNotNull { n -> SuggestionSource.entries.firstOrNull { it.configName() == n } }.toSet(),
    autoExitSeconds = evenAi.autoExitS,
    searchEngineUrl = evenAi.searchEngineUrl,
)

internal fun AppConfig.withEvenAi(e: EvenAiSettings): AppConfig = copy(
    evenAi = evenAi.copy(
        backend = e.backend.configName(),
        // In the config's own order, so a save without changes rewrites nothing.
        suggestionSources = EvenAiConfig.SOURCES.filter { n -> e.suggestionSources.any { it.configName() == n } },
        autoExitS = e.autoExitSeconds,
        searchEngineUrl = e.searchEngineUrl.trim(),
    ),
)

private fun decodeValue(json: String): SettingValue? {
    val e: JsonElement = runCatching { Json.parseToJsonElement(json) }.getOrNull() ?: return null
    return when (e) {
        is JsonArray -> SettingValue.TextList(e.mapNotNull { (it as? JsonPrimitive)?.content })
        is JsonPrimitive -> when {
            e.isString -> SettingValue.Text(e.content)
            e.booleanOrNull != null -> SettingValue.Flag(e.booleanOrNull!!)
            // A Real is always written with a point or an exponent, so a bare integer is an Integer.
            e.longOrNull != null -> SettingValue.Integer(e.longOrNull!!)
            e.doubleOrNull != null -> SettingValue.Real(e.doubleOrNull!!)
            else -> null
        }
        else -> null
    }
}

private fun encodeValue(v: SettingValue): String? = when (v) {
    is SettingValue.Text -> JsonPrimitive(v.value).toString()
    is SettingValue.Flag -> v.value.toString()
    is SettingValue.Integer -> v.value.toString()
    is SettingValue.Real -> v.value.takeIf { it.isFinite() }?.let { d ->
        JsonPrimitive(d).toString().let { if ('.' in it || 'e' in it || 'E' in it) it else "$it.0" }
    }
    is SettingValue.TextList -> JsonArray(v.values.map(::JsonPrimitive)).toString()
    // No provider field takes pairs.
    is SettingValue.Pairs -> null
}
