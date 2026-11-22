package net.prototux.nothingeven.core.providers.search

import net.prototux.nothingeven.core.providers.Provider
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.ProviderResult

/** [snippet] is the engine's excerpt, possibly empty. */
data class SearchHit(val title: String, val url: String, val snippet: String)

/** Web search for the assistant (an LLM tool) and the Even AI "Search engine" setting (2.4.1 `aiAgentSearchEngine`). */
interface SearchProvider : Provider {
    /** At most [n] hits, best first. */
    suspend fun search(q: String, n: Int): ProviderResult<List<SearchHit>>

    companion object Kind : ProviderKind<SearchProvider>("search")
}
