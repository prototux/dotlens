package net.prototux.nothingeven.core.features.firmware

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import net.prototux.nothingeven.core.link.LinkMetric
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

data class LinkQuality(val verdict: Verdict, val detail: String)

/**
 * Judges the glasses link from the driver's [LinkMetric]s before an update: no recovery, bad watchdog tick or
 * failed write in the last [window], and acknowledged frames with a median latency under [MAX_MEDIAN_ACK].
 * Feed [record] from the driver's metrics sink (it returns at once and is safe from any thread). The thresholds
 * are ours, unverified on hardware.
 */
class LinkQualityMonitor(
    private val timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
    private val window: Duration = WINDOW,
) {
    private class Sample(val at: ComparableTimeMark, val metric: LinkMetric)

    private val samples = MutableStateFlow<List<Sample>>(emptyList())

    fun record(metric: LinkMetric) {
        val s = Sample(timeSource.markNow(), metric)
        samples.update { (it + s).takeLast(MAX_SAMPLES) }
    }

    fun assess(): LinkQuality {
        val recent = samples.value.filter { it.at.elapsedNow() <= window }.map { it.metric }
        val trouble = recent.filter { it is LinkMetric.Recovery || it is LinkMetric.BadTick || it is LinkMetric.WriteFailed }
        if (trouble.isNotEmpty()) {
            return LinkQuality(Verdict.Fail, "${trouble.size} recoveries, missed watchdog ticks or failed writes in the last $window")
        }
        val acks = recent.filterIsInstance<LinkMetric.AckLatency>().map { it.latency }.sorted()
        if (acks.isEmpty()) return LinkQuality(Verdict.Unknown, "no acknowledged frame in the last $window yet")
        val median = acks[acks.size / 2]
        if (median > MAX_MEDIAN_ACK) return LinkQuality(Verdict.Fail, "median acknowledgement $median over ${acks.size} frames")
        return LinkQuality(Verdict.Pass, "median acknowledgement $median over ${acks.size} frames, no recovery in the last $window")
    }

    companion object {
        val WINDOW: Duration = 2.minutes

        /** Ours: official acks take under 0.6 s (`G2DriverConfig.portTimeout`). */
        val MAX_MEDIAN_ACK: Duration = 1.seconds

        private const val MAX_SAMPLES = 512
    }
}
