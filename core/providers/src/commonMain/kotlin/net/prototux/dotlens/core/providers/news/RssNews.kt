package net.prototux.nothingeven.core.providers.news

import io.ktor.client.HttpClient
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderFactory
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.http.fetchText
import net.prototux.nothingeven.core.providers.http.redact
import net.prototux.nothingeven.core.providers.map
import net.prototux.nothingeven.core.providers.mergeSources
import net.prototux.nothingeven.core.providers.settings.SettingError
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema
import net.prototux.nothingeven.core.providers.settings.isHttpUrl

data class RssConfig(val feeds: List<String>, val maxItems: Int)

/**
 * RSS 2.0 / Atom headlines from several feeds, newest first (v1 `fetch_news`). A dead feed is reported as a
 * problem while the others still show; undated items sort last.
 */
class RssNews(private val cfg: RssConfig, private val http: HttpClient) : NewsProvider {
    override suspend fun headlines(): ProviderResult<List<NewsItem>> {
        val perFeed = cfg.feeds.map { url -> http.fetchText(url).parsed(url) }
        return mergeSources(perFeed).map { items ->
            items.sortedByDescending { it.published }.take(cfg.maxItems)
        }
    }

    private fun ProviderResult<String>.parsed(url: String): ProviderResult<List<NewsItem>> = when (this) {
        is ProviderResult.Failed -> this
        is ProviderResult.Ok -> try {
            ProviderResult.Ok(FeedParser.parse(value, fallbackSource = redact(url).substringAfter("://")))
        } catch (e: XmlException) {
            ProviderResult.Failed(ProviderError.BadResponse("${redact(url)}: unreadable feed (${e.message})"))
        }
    }
}

object RssFactory : ProviderFactory<RssConfig, NewsProvider> {
    override val kind: ProviderKind<NewsProvider> = NewsProvider
    override val id = "rss"
    override val evenCloud = false
    override val schema = SettingsSchema(
        listOf(
            SettingField("feeds", SettingType.TextList, "Feed URLs", required = true),
            SettingField("max_items", SettingType.Integer, "Headlines", default = SettingValue.Integer(12), range = 1.0..50.0),
        ),
        checks = listOf(::feedsAreUrls),
    )

    override fun config(values: SettingValues) = RssConfig(values.list("feeds"), values.int("max_items").toInt())

    override fun create(cfg: RssConfig, http: HttpFactory): NewsProvider = RssNews(cfg, http.client(FeatureId("provider:news/$id")))

    private fun feedsAreUrls(v: SettingValues): SettingError? =
        v.list("feeds").firstOrNull { !isHttpUrl(it) }?.let { SettingError("feeds", "Not an http(s) URL: ${redact(it)}") }
}
