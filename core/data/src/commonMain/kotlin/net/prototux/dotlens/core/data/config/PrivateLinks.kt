package net.prototux.nothingeven.core.data.config

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import net.prototux.nothingeven.core.data.debug.Redaction

/**
 * D55 (I105): the private calendar and feed links of a config, by config path. They carry their token (and often
 * the account's e-mail) in the URL, so they act like passwords: they live in the SecretStore
 * ([net.prototux.nothingeven.core.data.SecretKeys.PRIVATE_LINKS], one JSON object) and config.toml holds none.
 * Every link under a link-named key ([Redaction.isLinkName]: `calendar.ics_urls`, `news.feeds`, a provider's
 * `ics_urls` or `feeds` in `[providers] values`) counts, public feeds included: telling a capability link from a
 * public one by its shape would miss some, and a public feed costs nothing in the store. The app's default feed
 * list (one public feed) is not a user link and stays the file's default.
 */
data class PrivateLinks(val byPath: Map<String, List<String>> = emptyMap()) {
    fun isEmpty(): Boolean = byPath.isEmpty()

    /** Every link, for the debug bundle's mask-by-value list. */
    fun all(): List<String> = byPath.values.flatten()

    /** [config] (as the file holds it) with these links in place: the config the app works on. */
    fun into(config: AppConfig): AppConfig {
        val providerItems = byPath.filterKeys { it.startsWith(PROVIDERS) }.map { (path, links) ->
            "${path.removePrefix(PROVIDERS)}=${JSON.encodeToString(LIST, links)}"
        }
        return config.copy(
            calendar = config.calendar.copy(icsUrls = byPath[ICS] ?: config.calendar.icsUrls),
            news = config.news.copy(feeds = byPath[FEEDS] ?: config.news.feeds),
            providers = config.providers.copy(values = config.providers.values.filterNot(::isLinkItem) + providerItems),
        )
    }

    /** Merges [other] in: a path in both keeps this one's links, then [other]'s not already there. */
    fun union(other: PrivateLinks): PrivateLinks =
        PrivateLinks((byPath.keys + other.byPath.keys).associateWith { (byPath[it].orEmpty() + other.byPath[it].orEmpty()).distinct() })

    fun encode(): String = JSON.encodeToString(MAP, byPath)

    companion object {
        const val ICS = "calendar.ics_urls"
        const val FEEDS = "news.feeds"
        private const val PROVIDERS = "providers."
        private val DEFAULT_FEEDS = NewsConfig().feeds

        private val JSON = Json { ignoreUnknownKeys = true }
        private val LIST = ListSerializer(String.serializer())
        private val MAP = MapSerializer(String.serializer(), LIST)

        /**
         * The links [config] holds: its ICS links when there are any, its feeds when they are not the default
         * (an emptied list included), and every link list in `[providers] values`.
         */
        fun of(config: AppConfig): PrivateLinks {
            val out = mutableMapOf<String, List<String>>()
            if (config.calendar.icsUrls.isNotEmpty()) out[ICS] = config.calendar.icsUrls
            if (config.news.feeds != DEFAULT_FEEDS) out[FEEDS] = config.news.feeds
            for (item in config.providers.values) {
                if (isLinkItem(item)) out[PROVIDERS + item.substringBefore('=')] = linksOf(item).orEmpty()
            }
            return PrivateLinks(out)
        }

        /** [config] without any user link: what config.toml holds. */
        fun strip(config: AppConfig): AppConfig = config.copy(
            calendar = config.calendar.copy(icsUrls = emptyList()),
            news = config.news.copy(feeds = DEFAULT_FEEDS),
            providers = config.providers.copy(values = config.providers.values.filterNot(::isLinkItem)),
        )

        /** Null for a stored value that is not this shape (a hand edit): nothing is taken from it. */
        fun decode(text: String): PrivateLinks? = runCatching { PrivateLinks(JSON.decodeFromString(MAP, text)) }.getOrNull()

        /** `kind.id.field=<JSON list of strings>` with a link-named field. */
        private fun isLinkItem(item: String): Boolean =
            Redaction.isLinkName(item.substringBefore('=').substringAfterLast('.')) && linksOf(item) != null

        private fun linksOf(item: String): List<String>? = runCatching { JSON.decodeFromString(LIST, item.substringAfter('=')) }.getOrNull()
    }
}
