package net.prototux.nothingeven.core.features.conversate.eval

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.roundToInt
import kotlin.time.Duration

/** One card the replay showed: when, after which segment, its kind, the human label of that segment. */
data class EvalCard(val at: Duration, val segment: Int, val kind: String, val label: String, val decidedBy: String) {
    /** The card's kind is the cue the label asked for. */
    val correct: Boolean get() = kind == label

    /** The moment wanted some cue, maybe of another kind. */
    val useful: Boolean get() = label != EvalTranscript.NONE
}

/**
 * The replay's numbers (PLAN §6): [precision] (cards of the labelled kind / cards), [usefulShare] (cards at a
 * labelled moment / cards), [recall] (labelled moments that got a card / labelled moments), [staleDrops] and
 * [cardsPerMinute]. [modelFailure] says why the rules stood in for the model.
 */
data class EvalReport(
    val name: String,
    val model: String,
    val modelFailure: String?,
    val segments: Int,
    val labelled: Int,
    val cards: List<EvalCard>,
    val staleDrops: Int,
    val minutes: Double,
) {
    val precision: Double get() = share(cards.count { it.correct }, cards.size)
    val usefulShare: Double get() = share(cards.count { it.useful }, cards.size)
    val recall: Double get() = share(cards.filter { it.useful }.map { it.segment }.toSet().size, labelled)
    val cardsPerMinute: Double get() = if (minutes > 0.0) cards.size / minutes else 0.0
    val perKind: Map<String, Int> get() = cards.groupingBy { it.kind }.eachCount()

    fun toText(): String = buildString {
        append("$name: $model").append(modelFailure?.let { " (failed: $it; the rules decided)" } ?: "").append('\n')
        append("segments $segments, labelled $labelled, ${fmt(minutes)} min\n")
        append("cards ${cards.size} (${fmt(cardsPerMinute)}/min), precision ${pct(precision)}, at a labelled moment ${pct(usefulShare)}, ")
        append("recall ${pct(recall)}, stale drops $staleDrops\n")
        if (perKind.isNotEmpty()) append("by kind: ").append(perKind.entries.joinToString { "${it.key} ${it.value}" }).append('\n')
    }

    fun toJson(): String = buildJsonObject {
        put("name", name)
        put("model", model)
        put("model_failure", modelFailure?.let { JsonPrimitive(it) } ?: JsonNull)
        put("segments", segments)
        put("labelled", labelled)
        put("minutes", minutes)
        put("cards", cards.size)
        put("precision", precision)
        put("useful_share", usefulShare)
        put("recall", recall)
        put("stale_drops", staleDrops)
        put("cards_per_minute", cardsPerMinute)
        put("detail", buildJsonArray {
            cards.forEach { c ->
                add(buildJsonObject {
                    put("at_s", c.at.inWholeMilliseconds / 1000.0)
                    put("segment", c.segment)
                    put("kind", c.kind)
                    put("label", c.label)
                    put("decided_by", c.decidedBy)
                })
            }
        })
    }.toString()

    private fun share(n: Int, of: Int): Double = if (of == 0) 0.0 else n.toDouble() / of

    private fun pct(v: Double): String = "${(v * 100).roundToInt()}%"

    private fun fmt(v: Double): String = ((v * 100).roundToInt() / 100.0).toString()
}
