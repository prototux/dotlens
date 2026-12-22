package net.prototux.dotlens.core.features.conversate

import net.prototux.dotlens.core.features.conversate.engine.EngineStats
import kotlin.time.Duration

/** One final caption; [at] is time since the session started. */
data class CaptionLine(val at: Duration, val speaker: String?, val text: String)

/** What the app's Conversate screen shows. [lines] keeps the newest [ConversateState.MAX_LINES]. */
data class ConversateState(
    /** Counts the sessions since the app started. */
    val id: Int = 0,
    val running: Boolean = false,
    val note: String? = null,
    val decisionModel: String = ConversateSettings.RULES,
    val partial: String = "",
    val lines: List<CaptionLine> = emptyList(),
    val cues: List<ShownCue> = emptyList(),
    val stats: EngineStats = EngineStats(),
    val summaries: List<MidSummary> = emptyList(),
    /** The last finished session's summary and insights. */
    val summary: String = "",
    val insights: SessionInsights? = null,
    /** Why the session could not start or lost something, for the screen; null when all is well. */
    val problem: String? = null,
) {
    companion object {
        const val MAX_LINES = 200
    }
}
