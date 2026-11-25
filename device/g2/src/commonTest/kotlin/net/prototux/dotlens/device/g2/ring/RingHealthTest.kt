package net.prototux.nothingeven.device.g2.ring

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import net.prototux.nothingeven.core.device.HealthMetric
import net.prototux.nothingeven.core.device.HealthRecord

/** Daily record layouts of `RING.md`; the first three vectors are evenapp v1 `tests/test_ring_frame.py`. */
class RingHealthTest {
    private fun u8(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    private fun le(v: Long, n: Int) = ByteArray(n) { ((v ushr (8 * it)) and 0xFF).toByte() }
    private fun u16(vararg v: Int) = v.fold(ByteArray(0)) { acc, x -> acc + le(x.toLong(), 2) }

    private val midnight = 1_700_000_000L
    private val day = Instant.fromEpochSeconds(midnight)

    @Test
    fun vitalsGiveTheSpotReadingAndHourlyBuckets() {
        val data = u8(2) + le(60, 2) + le(midnight, 4) + le(midnight + 3600, 4) + u8(72) + u8(9, 70, 88, 60)
        val r = assertIs<RingHealthResult.Records>(RingHealth.decode(RingHealth.HEART_RATE, data))
        assertEquals(60.minutes, r.utcOffset)
        assertEquals(day, r.midnight)
        assertEquals(
            listOf(
                HealthRecord(HealthMetric.HeartRate, day + 1.hours, Duration.ZERO, 72.0),
                HealthRecord(HealthMetric.HeartRate, day + 9.hours, 1.hours, 70.0, 88.0, 60.0),
            ),
            r.records,
        )
    }

    @Test
    fun hrvUsesWideValuesAndSevenByteHours() {
        // v1's vector plus a second hour: v1 stepped 6 bytes and misread every hour after the first.
        val data = u8(1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0) + u16(120) + u8(3) + u16(100, 140, 80) + u8(5) + u16(110, 150, 90)
        val r = assertIs<RingHealthResult.Records>(RingHealth.decode(RingHealth.HRV, data))
        val epoch = Instant.fromEpochSeconds(0)
        // No timestamp for the current value (0): no spot reading.
        assertEquals(
            listOf(
                HealthRecord(HealthMetric.Hrv, epoch + 3.hours, 1.hours, 100.0, 140.0, 80.0),
                HealthRecord(HealthMetric.Hrv, epoch + 5.hours, 1.hours, 110.0, 150.0, 90.0),
            ),
            r.records,
        )
    }

    @Test
    fun activityGivesThreeRecordsPerTenMinuteBucketAndDropsEmptyOnes() {
        val data = u8(3) + le(-120, 2) + le(midnight, 4) +
            u8(0) + u16(120, 7, 12) + u8(1) + u16(80, 7, 12) + u8(2) + u16(0, 0, 0)
        val r = assertIs<RingHealthResult.Records>(RingHealth.decode(RingHealth.ACTIVITY, data))
        assertEquals((-2).hours, r.utcOffset)
        assertEquals(6, r.records.size)
        assertEquals(200.0, r.records.filter { it.metric == HealthMetric.Steps }.sumOf { it.avg })
        assertEquals(
            HealthRecord(HealthMetric.TotalKcal, day + 10.minutes, 10.minutes, 12.0),
            r.records.last(),
        )
    }

    @Test
    fun allZeroHoursAreNoReading() {
        val data = u8(1) + le(0, 2) + le(midnight, 4) + le(0, 4) + u8(0) + u8(4, 0, 0, 0)
        assertEquals(emptyList(), assertIs<RingHealthResult.Records>(RingHealth.decode(RingHealth.SPO2, data)).records)
    }

    @Test
    fun sleepKeepsTheRawPayloadAndDecodesOnlyTheDayHeader() {
        val data = u8(1) + le(60, 2) + le(midnight, 4) + u8(9, 8, 7, 6, 5)
        val sleep = assertIs<RingHealthResult.Sleep>(RingHealth.decode(RingHealth.SLEEP, data)).record
        assertContentEquals(data, sleep.raw)
        assertEquals(day, sleep.midnight)
        assertEquals(60.minutes, sleep.utcOffset)

        val short = assertIs<RingHealthResult.Sleep>(RingHealth.decode(RingHealth.SLEEP, u8(1, 2, 3))).record
        assertContentEquals(u8(1, 2, 3), short.raw)
        assertNull(short.midnight)
    }

    @Test
    fun shortPayloadsAndUnknownMetricsAreUndecodableNotGuessed() {
        assertIs<RingHealthResult.Undecodable>(RingHealth.decode(RingHealth.TEMPERATURE, u8(1, 2, 3, 4, 5)))
        assertIs<RingHealthResult.Undecodable>(RingHealth.decode(RingHealth.HRV, ByteArray(12)))
        assertIs<RingHealthResult.Undecodable>(RingHealth.decode(RingHealth.ACTIVITY, ByteArray(6)))
        assertIs<RingHealthResult.Undecodable>(RingHealth.decode(9, ByteArray(20)))
    }
}
