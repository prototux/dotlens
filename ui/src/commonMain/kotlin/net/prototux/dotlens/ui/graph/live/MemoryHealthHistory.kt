package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import net.prototux.nothingeven.core.device.HealthRecord
import net.prototux.nothingeven.ui.graph.BatteryDevice
import net.prototux.nothingeven.ui.graph.BatterySample
import net.prototux.nothingeven.ui.graph.HealthHistory
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * [HealthHistory] for this run only, like the settings (decision I24): where battery and health history are
 * stored (a :core:data table) is the architect's data-model call. Thread-safe.
 *
 * A battery level is kept when it differs from the device's last sample or [heartbeat] has passed since it, so
 * a flat stretch still shows on the time axis without one sample per status update.
 */
class MemoryHealthHistory(
    private val clock: Clock = Clock.System,
    private val heartbeat: Duration = BATTERY_HEARTBEAT,
) : HealthHistory {
    private val samples = MutableStateFlow<List<BatterySample>>(emptyList())
    private val buckets = MutableStateFlow<List<HealthRecord>>(emptyList())

    override val battery: StateFlow<List<BatterySample>> = samples.asStateFlow()
    override val records: StateFlow<List<HealthRecord>> = buckets.asStateFlow()

    fun recordBattery(device: BatteryDevice, level: Int) {
        val now = clock.now()
        samples.update { list ->
            val last = list.lastOrNull { it.device == device }
            if (last != null && last.level == level && now - last.at < heartbeat) list
            else (list + BatterySample(now, device, level)).takeLast(MAX_BATTERY_SAMPLES)
        }
    }

    fun record(record: HealthRecord) = buckets.update { list ->
        val kept = list.filterNot { it.metric == record.metric && it.start == record.start }
        (kept + record).sortedBy { it.start }.takeLast(MAX_RECORDS)
    }

    companion object {
        val BATTERY_HEARTBEAT: Duration = 10.minutes

        /** Two weeks of changes on three devices at one sample per 10 minutes, about. */
        const val MAX_BATTERY_SAMPLES = 6_000

        /** Seven metrics, hourly vitals and 10-minute activity buckets: about two weeks. */
        const val MAX_RECORDS = 10_000
    }
}
