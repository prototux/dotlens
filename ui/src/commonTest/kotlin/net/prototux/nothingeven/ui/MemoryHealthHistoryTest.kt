package net.prototux.nothingeven.ui

import net.prototux.nothingeven.core.device.HealthMetric
import net.prototux.nothingeven.core.device.HealthRecord
import net.prototux.nothingeven.ui.graph.BatteryDevice
import net.prototux.nothingeven.ui.graph.live.MemoryHealthHistory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class MemoryHealthHistoryTest {
    private class StepClock(var now: Instant = Instant.fromEpochSeconds(1_800_000_000)) : Clock {
        override fun now(): Instant = now
        fun advance(d: Duration) {
            now += d
        }
    }

    @Test
    fun aSteadyLevelIsKeptOnlyOncePerHeartbeat() {
        val clock = StepClock()
        val history = MemoryHealthHistory(clock, heartbeat = 10.minutes)
        history.recordBattery(BatteryDevice.Ring, 80)
        clock.advance(1.minutes)
        history.recordBattery(BatteryDevice.Ring, 80)
        history.recordBattery(BatteryDevice.LeftLens, 80)
        clock.advance(10.minutes)
        history.recordBattery(BatteryDevice.Ring, 80)
        history.recordBattery(BatteryDevice.Ring, 79)

        assertEquals(
            listOf(BatteryDevice.Ring to 80, BatteryDevice.LeftLens to 80, BatteryDevice.Ring to 80, BatteryDevice.Ring to 79),
            history.battery.value.map { it.device to it.level },
        )
    }

    @Test
    fun aResentBucketReplacesTheOldOneAndRecordsStaySorted() {
        val history = MemoryHealthHistory(StepClock())
        val t0 = Instant.fromEpochSeconds(1_800_000_000)
        history.record(HealthRecord(HealthMetric.HeartRate, t0 + 1.hours, 1.hours, 60.0))
        history.record(HealthRecord(HealthMetric.HeartRate, t0, 1.hours, 58.0))
        history.record(HealthRecord(HealthMetric.SpO2, t0, 1.hours, 97.0))
        history.record(HealthRecord(HealthMetric.HeartRate, t0 + 1.hours, 1.hours, 62.0))

        val records = history.records.value
        assertEquals(3, records.size)
        assertEquals(listOf(t0, t0, t0 + 1.hours), records.map { it.start })
        assertEquals(62.0, records.last().avg)
    }
}
