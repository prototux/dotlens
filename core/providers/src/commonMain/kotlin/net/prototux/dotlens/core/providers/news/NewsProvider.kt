package net.prototux.dotlens.core.providers.news

import net.prototux.dotlens.core.providers.Provider
import net.prototux.dotlens.core.providers.ProviderKind
import net.prototux.dotlens.core.providers.ProviderResult
import kotlin.time.Instant

data class NewsItem(
    val title: String,
    val source: String,
    val summary: String,
    val link: String,
    val published: Instant?,
)

interface NewsProvider : Provider {
    /** Newest first. */
    suspend fun headlines(): ProviderResult<List<NewsItem>>

    companion object Kind : ProviderKind<NewsProvider>("news")
}
