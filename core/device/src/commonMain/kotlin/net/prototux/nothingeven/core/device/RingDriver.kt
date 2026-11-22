package net.prototux.nothingeven.core.device

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import net.prototux.nothingeven.core.link.LinkState
import kotlin.time.Duration
import kotlin.time.Instant

data class RingStatus(
    val link: LinkState = LinkState.Idle,
    val battery: Int? = null,
    val charging: Boolean? = null,
    val wearing: Boolean? = null,
    val firmware: String? = null,
    val hand: Hand? = null,
)

/** Metrics of the R1 daily records (`RING.md` §Commands); sleep stages are not decoded yet. */
enum class HealthMetric { HeartRate, SpO2, Temperature, Hrv, Steps, ActiveKcal, TotalKcal }

/** One aggregated bucket: hourly for vitals, 10 minutes for activity (where avg is the bucket total). */
data class HealthRecord(
    val metric: HealthMetric,
    val start: Instant,
    val period: Duration,
    val avg: Double,
    val max: Double? = null,
    val min: Double? = null,
)

interface DfuEngine {
    /** Cold flow: collecting starts the update, cancelling aborts it. */
    fun install(image: FirmwareImage): Flow<FirmwareProgress>
}

interface RingDriver {
    val status: StateFlow<RingStatus>
    val health: Flow<HealthRecord>

    /** Connects to the paired ring and keeps the link alive until cancelled. */
    suspend fun run()

    /** Tells [glasses] to accept this ring's input. */
    suspend fun registerWith(glasses: GlassesDriver): PortResult

    /** Null where ring DFU is not available (desktop at first, D22). */
    fun dfu(): DfuEngine?
}
