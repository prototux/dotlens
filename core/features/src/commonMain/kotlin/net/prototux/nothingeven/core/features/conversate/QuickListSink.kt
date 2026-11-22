package net.prototux.nothingeven.core.features.conversate

/** One thing somebody agreed to do, found in a finished conversation. */
data class ActionItem(val text: String, val owner: String? = null, val due: String? = null)

sealed interface SinkResult {
    data class Added(val count: Int) : SinkResult

    data class Failed(val reason: String) : SinkResult
}

/**
 * Where Conversate's action items go (PLAN §4b: "action items -> QuickList"). The QuickList feature implements it
 * on its chosen back-end (CalDAV VTODO, the Android tasks provider or the local database, D30); [source] names the
 * conversation, e.g. "Conversation 2026-11-22 15:02", for the item's note. Must not throw.
 */
fun interface QuickListSink {
    suspend fun add(items: List<ActionItem>, source: String): SinkResult
}
