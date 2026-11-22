package net.prototux.nothingeven.device.g2.ring

import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import net.prototux.nothingeven.core.device.HealthMetric
import net.prototux.nothingeven.core.device.HealthRecord
import net.prototux.nothingeven.device.g2.frame.u8

/**
 * A sleep record (metric 6). `RING.md` says it comes as a summary/stage form or an interval-only form and
 * documents neither layout, so only the daily header the other metrics share is decoded, when the payload is
 * long enough; [raw] is always the whole payload so a later decoder can re-read stored records.
 * Whether sleep uses that header is unverified on hardware.
 */
class SleepRecord(
    val raw: ByteArray,
    val utcOffset: Duration? = null,
    val midnight: Instant? = null,
) {
    override fun toString(): String = "SleepRecord(midnight=$midnight, utcOffset=$utcOffset, ${raw.size} B)"
}

sealed interface RingHealthResult {
    /** The day's buckets, plus a spot reading ([HealthRecord.period] zero) for vitals. */
    data class Records(val utcOffset: Duration, val midnight: Instant, val records: List<HealthRecord>) : RingHealthResult

    class Sleep(val record: SleepRecord) : RingHealthResult

    data class Undecodable(val metric: Int, val reason: String) : RingHealthResult
}

/**
 * Decoder for the R1 daily health records (module health, sub-command [HEALTH_SUB_DAILY], command = metric).
 * Layouts from `RING.md` "Commands", ported from evenapp v1 `ring_frame.py` (`parse_daily`):
 *
 * - vitals (1 heart rate, 2 SpO2, 3 temperature): `[0] count [1..2] tz minutes s16 [3..6] local midnight u32
 *   [7..10] time of the current reading u32 [11] current u8`, then hourly `[hour][avg][max][min]` u8s;
 * - HRV (4): the same with u16 values (current at [11..12], 7-byte hourly records `[hour u8]` + three u16s;
 *   v1 stepped 6 bytes, which misaligns every record after the first, while its one-record test vector fits 7);
 * - activity (5): `[0] count [1..2] tz [3..6] local midnight`, then 10-minute buckets
 *   `[slot][steps u16][active kcal u16][total kcal u16]` (in [HealthRecord.avg], the bucket total).
 *
 * Unverified on hardware: that "local midnight" is the epoch second of the wearer's midnight (not a
 * local-wall-clock epoch), the units (temperature in °C as sent, HRV in ms), and the record count's meaning
 * (v1's test vector has count 2 with one hourly record), so records are read up to the payload's end instead.
 * A bucket that is all zeros is read as "no reading" and dropped.
 */
object RingHealth {
    const val HEALTH_SUB_DAILY = 1

    const val HEART_RATE = 1
    const val SPO2 = 2
    const val TEMPERATURE = 3
    const val HRV = 4
    const val ACTIVITY = 5
    const val SLEEP = 6

    /** Every metric the ring is asked for on a sync. v1 asked 1-5; asking for sleep (6) is unverified on hardware. */
    val METRICS: List<Int> = listOf(HEART_RATE, SPO2, TEMPERATURE, HRV, ACTIVITY, SLEEP)

    private const val DAY_HEADER = 7
    private const val VITALS_HEADER = 11
    private const val HOURS_PER_DAY = 24
    private const val ACTIVITY_SLOTS = 144
    private const val ACTIVITY_RECORD = 7
    private val ACTIVITY_SLOT = 10.minutes

    fun decode(metric: Int, data: ByteArray): RingHealthResult = when (metric) {
        HEART_RATE -> vitals(metric, HealthMetric.HeartRate, data, wide = false)
        SPO2 -> vitals(metric, HealthMetric.SpO2, data, wide = false)
        TEMPERATURE -> vitals(metric, HealthMetric.Temperature, data, wide = false)
        HRV -> vitals(metric, HealthMetric.Hrv, data, wide = true)
        ACTIVITY -> activity(data)
        SLEEP -> RingHealthResult.Sleep(sleep(data))
        else -> RingHealthResult.Undecodable(metric, "unknown metric")
    }

    private fun vitals(metric: Int, kind: HealthMetric, data: ByteArray, wide: Boolean): RingHealthResult {
        val size = if (wide) 2 else 1
        val first = VITALS_HEADER + size
        if (data.size < first) return RingHealthResult.Undecodable(metric, "${data.size} B, header needs $first")
        val midnight = Instant.fromEpochSeconds(data.u32(3))
        val value = { i: Int -> if (wide) data.u16(i) else data.u8(i) }
        val out = mutableListOf<HealthRecord>()
        val current = value(VITALS_HEADER)
        val at = data.u32(DAY_HEADER)
        if (current != 0 && at != 0L) out += HealthRecord(kind, Instant.fromEpochSeconds(at), Duration.ZERO, current.toDouble())

        val record = 1 + 3 * size
        var off = first
        while (off + record <= data.size && off < first + HOURS_PER_DAY * record) {
            val hour = data.u8(off)
            val avg = value(off + 1)
            val max = value(off + 1 + size)
            val min = value(off + 1 + 2 * size)
            if (hour < HOURS_PER_DAY && (avg or max or min) != 0) {
                out += HealthRecord(kind, midnight + hour.hours, 1.hours, avg.toDouble(), max.toDouble(), min.toDouble())
            }
            off += record
        }
        return RingHealthResult.Records(data.tzOffset(), midnight, out)
    }

    private fun activity(data: ByteArray): RingHealthResult {
        if (data.size < DAY_HEADER) return RingHealthResult.Undecodable(ACTIVITY, "${data.size} B, header needs $DAY_HEADER")
        val midnight = Instant.fromEpochSeconds(data.u32(3))
        val out = mutableListOf<HealthRecord>()
        var off = DAY_HEADER
        while (off + ACTIVITY_RECORD <= data.size && off < DAY_HEADER + ACTIVITY_SLOTS * ACTIVITY_RECORD) {
            val slot = data.u8(off)
            val steps = data.u16(off + 1)
            val active = data.u16(off + 3)
            val total = data.u16(off + 5)
            if (slot < ACTIVITY_SLOTS && (steps or active or total) != 0) {
                val start = midnight + ACTIVITY_SLOT * slot
                out += HealthRecord(HealthMetric.Steps, start, ACTIVITY_SLOT, steps.toDouble())
                out += HealthRecord(HealthMetric.ActiveKcal, start, ACTIVITY_SLOT, active.toDouble())
                out += HealthRecord(HealthMetric.TotalKcal, start, ACTIVITY_SLOT, total.toDouble())
            }
            off += ACTIVITY_RECORD
        }
        return RingHealthResult.Records(data.tzOffset(), midnight, out)
    }

    private fun sleep(data: ByteArray): SleepRecord =
        if (data.size < DAY_HEADER) SleepRecord(data.copyOf())
        else SleepRecord(data.copyOf(), data.tzOffset(), Instant.fromEpochSeconds(data.u32(3)))

    private fun ByteArray.tzOffset(): Duration = (u16(1).toShort().toInt() * 60).seconds
}

internal fun ByteArray.u32(i: Int): Long =
    u8(i).toLong() or (u8(i + 1).toLong() shl 8) or (u8(i + 2).toLong() shl 16) or (u8(i + 3).toLong() shl 24)
