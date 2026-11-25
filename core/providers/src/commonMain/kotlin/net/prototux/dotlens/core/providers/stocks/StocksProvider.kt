package net.prototux.nothingeven.core.providers.stocks

import net.prototux.nothingeven.core.providers.Provider
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.ProviderResult

/** [changePercent] is null when the source has no change field. */
data class Quote(val symbol: String, val price: Double, val changePercent: Double?)

interface StocksProvider : Provider {
    /** In the configured symbol order; a symbol that failed is a problem of the Ok result. */
    suspend fun quotes(): ProviderResult<List<Quote>>

    companion object Kind : ProviderKind<StocksProvider>("stocks")
}
