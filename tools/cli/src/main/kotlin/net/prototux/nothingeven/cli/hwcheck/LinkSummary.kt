package net.prototux.nothingeven.cli.hwcheck

import kotlin.math.ceil
import net.prototux.nothingeven.core.link.LinkMetric

/** What one lens's link did during the check, from its [LinkMetric]s. Times in milliseconds. */
data class LensSummary(
    val lens: String,
    val mtu: Int?,
    /** `Le2M/Le2M` (tx/rx), the last one observed. */
    val phy: String?,
    val acks: Int,
    val ackP50Ms: Long?,
    val ackP95Ms: Long?,
    val ackMaxMs: Long?,
    val unmatchedAcks: Int,
    val writeFailures: Int,
    /** The longest run of bad watchdog ticks. */
    val worstBadTicks: Int,
    /** Recovery cause name -> count. */
    val recoveries: Map<String, Int>,
    /** Downtime of each reconnect, in order. */
    val reconnectsMs: List<Long>,
)

object LinkSummary {
    /** The G2 driver names its links `L` and `R` (`LinkId`); anything else keeps its name. */
    fun lensName(link: String): String = when (link) {
        "L" -> "Left"
        "R" -> "Right"
        else -> link
    }

    /** One summary per lens that reported anything, left before right. */
    fun of(metrics: List<TimedMetric>): List<LensSummary> =
        metrics.map { it.metric }.groupBy { lensName(it.link.name) }.toSortedMap().map { (lens, ms) -> summarise(lens, ms) }

    private fun summarise(lens: String, ms: List<LinkMetric>): LensSummary {
        val acks = ms.filterIsInstance<LinkMetric.AckLatency>().map { it.latency.inWholeMilliseconds }.sorted()
        val phy = ms.filterIsInstance<LinkMetric.PhyObserved>().lastOrNull()
        return LensSummary(
            lens = lens,
            mtu = ms.filterIsInstance<LinkMetric.MtuNegotiated>().lastOrNull()?.mtu,
            phy = phy?.let { "${it.tx}/${it.rx}" },
            acks = acks.size,
            ackP50Ms = percentile(acks, 50.0),
            ackP95Ms = percentile(acks, 95.0),
            ackMaxMs = acks.lastOrNull(),
            unmatchedAcks = ms.count { it is LinkMetric.UnmatchedAck },
            writeFailures = ms.count { it is LinkMetric.WriteFailed },
            worstBadTicks = ms.filterIsInstance<LinkMetric.BadTick>().maxOfOrNull { it.consecutive } ?: 0,
            recoveries = ms.filterIsInstance<LinkMetric.Recovery>().groupingBy { it.cause.name }.eachCount().toSortedMap(),
            reconnectsMs = ms.filterIsInstance<LinkMetric.Reconnected>().map { it.downtime.inWholeMilliseconds },
        )
    }

    /** Nearest-rank percentile of an ascending list; null when it is empty. */
    fun percentile(sorted: List<Long>, p: Double): Long? {
        if (sorted.isEmpty()) return null
        val rank = ceil(p / 100.0 * sorted.size).toInt().coerceIn(1, sorted.size)
        return sorted[rank - 1]
    }
}
