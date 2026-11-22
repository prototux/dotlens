package net.prototux.nothingeven.ui.health

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import net.prototux.nothingeven.core.device.HealthMetric
import net.prototux.nothingeven.core.device.HealthRecord
import net.prototux.nothingeven.core.device.RingStatus
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.BatteryDevice
import net.prototux.nothingeven.ui.graph.BatterySample
import net.prototux.nothingeven.ui.home.Connection
import net.prototux.nothingeven.ui.home.LinkSummary
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

data class BatteryUi(val device: BatteryDevice, val latest: Int, val at: Instant, val points: List<Float>)

/** One ring metric over the window: [value] is the headline, [detail] the range or the bucket count. */
data class MetricUi(val metric: HealthMetric, val label: String, val value: String, val detail: String, val points: List<Float>)

data class HealthUi(
    val ring: Connection = Connection.NotPaired,
    /** Devices with at least one sample, in [BatteryDevice] order. */
    val battery: List<BatteryUi> = emptyList(),
    /** Metrics with at least one bucket, in [HealthMetric] order. */
    val metrics: List<MetricUi> = emptyList(),
    val sleep: String = HealthModel.SLEEP_NOT_DECODED,
)

/**
 * Battery history and the ring's health buckets over the last [window] of data. The window ends at the newest
 * sample, not at "now", so the screen shows the last day the ring synced even if that was yesterday.
 */
class HealthModel(graph: AppGraph, scope: CoroutineScope, private val window: Duration = DEFAULT_WINDOW) {
    private val health = graph.devices.health

    val state: StateFlow<HealthUi> =
        combine(graph.devices.ring, health.battery, health.records) { ring, battery, records -> toUi(ring, battery, records) }
            .stateIn(scope, SharingStarted.Eagerly, HealthUi())

    private fun toUi(ring: RingStatus?, battery: List<BatterySample>, records: List<HealthRecord>) = HealthUi(
        ring = if (ring == null) Connection.NotPaired else LinkSummary.of(ring.link),
        battery = BatteryDevice.entries.mapNotNull { batteryUi(it, battery) },
        metrics = HealthMetric.entries.mapNotNull { metricUi(it, records) },
    )

    private fun batteryUi(device: BatteryDevice, all: List<BatterySample>): BatteryUi? {
        val mine = all.filter { it.device == device }
        val last = mine.lastOrNull() ?: return null
        val shown = mine.filter { last.at - it.at <= window }
        return BatteryUi(device, last.level, last.at, shown.map { it.level.toFloat() })
    }

    private fun metricUi(metric: HealthMetric, all: List<HealthRecord>): MetricUi? {
        val mine = all.filter { it.metric == metric }
        val last = mine.lastOrNull() ?: return null
        val shown = mine.filter { last.start - it.start <= window }
        val unit = unitOf(metric)
        val value: String
        val detail: String
        if (isTotal(metric)) {
            value = "${format(shown.sumOf { it.avg }, metric)} $unit".trimEnd()
            detail = "Total of ${shown.size} buckets"
        } else {
            value = "${format(last.avg, metric)} $unit".trimEnd()
            val low = shown.minOf { it.min ?: it.avg }
            val high = shown.maxOf { it.max ?: it.avg }
            detail = "Range ${format(low, metric)}-${format(high, metric)} $unit".trimEnd()
        }
        return MetricUi(metric, labelOf(metric), value, detail, shown.map { it.avg.toFloat() })
    }

    companion object {
        val DEFAULT_WINDOW: Duration = 24.hours

        /** `RING.md`: only the sleep summary record is decodable, and the ring driver does not decode it yet. */
        const val SLEEP_NOT_DECODED = "Not decoded yet: the ring's sleep records are not read by this build."

        /** Activity buckets hold totals (`HealthRecord`), summed over the window; vitals are averages. */
        fun isTotal(metric: HealthMetric): Boolean =
            metric == HealthMetric.Steps || metric == HealthMetric.ActiveKcal || metric == HealthMetric.TotalKcal

        fun labelOf(metric: HealthMetric): String = when (metric) {
            HealthMetric.HeartRate -> "Heart rate"
            HealthMetric.SpO2 -> "Blood oxygen"
            HealthMetric.Temperature -> "Skin temperature"
            HealthMetric.Hrv -> "Heart rate variability"
            HealthMetric.Steps -> "Steps"
            HealthMetric.ActiveKcal -> "Active energy"
            HealthMetric.TotalKcal -> "Total energy"
            else -> metric.name
        }

        /** Units as `RING.md` names the metrics; the temperature scale (°C) is unverified on hardware. */
        fun unitOf(metric: HealthMetric): String = when (metric) {
            HealthMetric.HeartRate -> "bpm"
            HealthMetric.SpO2 -> "%"
            HealthMetric.Temperature -> "°C"
            HealthMetric.Hrv -> "ms"
            HealthMetric.Steps -> "steps"
            HealthMetric.ActiveKcal, HealthMetric.TotalKcal -> "kcal"
            else -> ""
        }

        /** Whole numbers, except temperature with one decimal. */
        fun format(v: Double, metric: HealthMetric): String =
            if (metric == HealthMetric.Temperature) ((v * 10).roundToInt() / 10.0).toString() else v.roundToInt().toString()
    }
}
