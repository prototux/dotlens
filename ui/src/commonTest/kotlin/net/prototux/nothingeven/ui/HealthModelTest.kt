package net.prototux.nothingeven.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.HealthMetric
import net.prototux.nothingeven.core.device.HealthRecord
import net.prototux.nothingeven.core.device.RingStatus
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.ui.graph.BatteryDevice
import net.prototux.nothingeven.ui.graph.BatterySample
import net.prototux.nothingeven.ui.health.HealthModel
import net.prototux.nothingeven.ui.home.Connection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class HealthModelTest {
    private val t0 = Instant.fromEpochSeconds(1_800_000_000)

    private fun hr(h: Int, avg: Double, max: Double? = null, min: Double? = null) =
        HealthRecord(HealthMetric.HeartRate, t0 + h.hours, 1.hours, avg, max, min)

    @Test
    fun nothingYet() = runTest {
        val model = HealthModel(FakeGraph(), backgroundScope)
        runCurrent()
        val ui = model.state.value
        assertEquals(Connection.NotPaired, ui.ring)
        assertTrue(ui.battery.isEmpty() && ui.metrics.isEmpty())
        assertEquals(HealthModel.SLEEP_NOT_DECODED, ui.sleep)
    }

    @Test
    fun vitalsShowTheLatestAverageAndTheWindowRange() = runTest {
        val graph = FakeGraph()
        graph.devices.ring.value = RingStatus(link = LinkState.Ready)
        // The 0 h bucket is 26 h before the newest one, so it is outside the 24 h window.
        graph.devices.health.records.value = listOf(hr(0, 40.0, min = 30.0), hr(10, 60.0, max = 95.0, min = 52.0), hr(26, 64.0))
        val model = HealthModel(graph, backgroundScope)
        runCurrent()

        val ui = model.state.value
        assertEquals(Connection.Connected, ui.ring)
        val m = ui.metrics.single()
        assertEquals("Heart rate", m.label)
        assertEquals("64 bpm", m.value)
        assertEquals("Range 52-95 bpm", m.detail)
        assertEquals(listOf(60f, 64f), m.points)
    }

    @Test
    fun activityIsSummedAndTemperatureKeepsADecimal() = runTest {
        val graph = FakeGraph()
        graph.devices.health.records.value = listOf(
            HealthRecord(HealthMetric.Temperature, t0, 1.hours, 36.54),
            HealthRecord(HealthMetric.Steps, t0, 10.minutes, 120.0),
            HealthRecord(HealthMetric.Steps, t0 + 10.minutes, 10.minutes, 380.0),
        )
        val model = HealthModel(graph, backgroundScope)
        runCurrent()

        val byMetric = model.state.value.metrics.associateBy { it.metric }
        assertEquals(listOf(HealthMetric.Temperature, HealthMetric.Steps), model.state.value.metrics.map { it.metric })
        assertEquals("36.5 °C", byMetric.getValue(HealthMetric.Temperature).value)
        assertEquals("500 steps", byMetric.getValue(HealthMetric.Steps).value)
        assertEquals("Total of 2 buckets", byMetric.getValue(HealthMetric.Steps).detail)
    }

    @Test
    fun batteryPerDeviceInDeviceOrder() = runTest {
        val graph = FakeGraph()
        graph.devices.health.battery.value = listOf(
            BatterySample(t0, BatteryDevice.Ring, 80),
            BatterySample(t0, BatteryDevice.LeftLens, 90),
            BatterySample(t0 + 1.hours, BatteryDevice.Ring, 74),
        )
        val model = HealthModel(graph, backgroundScope)
        runCurrent()

        val battery = model.state.value.battery
        assertEquals(listOf(BatteryDevice.LeftLens, BatteryDevice.Ring), battery.map { it.device })
        assertEquals(74, battery.last().latest)
        assertEquals(t0 + 1.hours, battery.last().at)
        assertEquals(listOf(80f, 74f), battery.last().points)
    }
}
