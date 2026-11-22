package net.prototux.nothingeven.ui.graph

import kotlinx.coroutines.flow.StateFlow
import net.prototux.nothingeven.core.device.HealthRecord
import kotlin.time.Instant

enum class BatteryDevice(val label: String) {
    LeftLens("Left lens"),
    RightLens("Right lens"),
    Ring("R1 ring"),
}

data class BatterySample(val at: Instant, val device: BatteryDevice, val level: Int)

/** What the Health screen reads: battery levels over time and the ring's health buckets. */
interface HealthHistory {
    /** Oldest first, capped by the implementation. */
    val battery: StateFlow<List<BatterySample>>

    /** Ordered by start; one per metric and start (a bucket the ring sends again replaces the old one). */
    val records: StateFlow<List<HealthRecord>>
}
