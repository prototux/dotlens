package net.prototux.nothingeven.core.sim.ring

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.HealthMetric
import net.prototux.nothingeven.core.device.HealthRecord
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.device.PairingStore
import net.prototux.nothingeven.core.link.Advert
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.link.BleCentral
import net.prototux.nothingeven.core.link.ConnectOpts
import net.prototux.nothingeven.core.link.ConnectResult
import net.prototux.nothingeven.core.link.GattLink
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.core.link.ScanFilter
import net.prototux.nothingeven.core.sim.RingSim
import net.prototux.nothingeven.core.sim.RingSimConfig
import net.prototux.nothingeven.core.sim.SimRecord
import net.prototux.nothingeven.core.sim.SimWorld
import net.prototux.nothingeven.device.g2.ring.R1Driver
import net.prototux.nothingeven.device.g2.ring.R1DriverConfig
import net.prototux.nothingeven.device.g2.ring.RingDiagnosis
import net.prototux.nothingeven.device.g2.ring.RingHealth
import net.prototux.nothingeven.device.g2.ring.RingHealthStore
import net.prototux.nothingeven.device.g2.ring.SleepRecord

/** The real R1 driver against [RingSim], in virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
class R1DriverOnSimTest {
    private class MemoryStore(private val fail: Boolean = false) : RingHealthStore {
        val records = mutableListOf<HealthRecord>()
        val sleep = mutableListOf<SleepRecord>()

        override suspend fun saveRecords(records: List<HealthRecord>) {
            if (fail) error("disk full")
            this.records += records
        }

        override suspend fun saveSleep(record: SleepRecord) {
            sleep += record
        }
    }

    /** Counts scans and links: the driver must reconnect to the cached address only (fix 14). */
    private class CountingCentral(private val inner: BleCentral) : BleCentral {
        var scans = 0
        val links = mutableListOf<BdAddr>()

        override fun scan(filter: ScanFilter): Flow<Advert> = inner.scan(filter).also { scans++ }

        override fun link(addr: BdAddr): GattLink = inner.link(addr).also { links += addr }
    }

    private class Rig(
        val world: SimWorld,
        val ring: RingSim,
        val central: CountingCentral,
        val store: MemoryStore,
        val driver: R1Driver,
    )

    private fun TestScope.rig(config: RingSimConfig = RingSimConfig(), store: MemoryStore = MemoryStore()): Rig {
        val world = SimWorld(backgroundScope, testScheduler.timeSource)
        val ring = RingSim(world, config)
        val central = CountingCentral(world.central())
        val pairing = object : PairingStore {
            override suspend fun load() = Pairing(GlassesModel.G2, emptyMap(), ring.addr, Instant.fromEpochSeconds(0))
            override suspend fun save(pairing: Pairing) {}
            override suspend fun clear() {}
        }
        val config = R1DriverConfig(read = simGattRead, timeSource = testScheduler.timeSource)
        return Rig(world, ring, central, store, R1Driver(central, pairing, store, config))
    }

    private fun TestScope.start(r: Rig) = backgroundScope.launch { r.driver.run() }

    private suspend fun R1Driver.reaches(state: LinkState, within: Duration = 3.minutes) =
        withTimeout(within) { status.first { it.link == state } }

    private suspend fun R1Driver.diagnoses(within: Duration = 3.minutes, test: (RingDiagnosis) -> Boolean) =
        withTimeout(within) { details.first { test(it.diagnosis) } }

    @Test
    fun readsBatteryAndDisThenSyncsEveryHealthMetricIntoTheStore() = runTest {
        val r = rig()
        val midnight = 1_700_000_000L
        val day = Instant.fromEpochSeconds(midnight)
        val sleepRaw = byteArrayOf(1, 60, 0, 0, 0, 0, 0, 42, 43)
        val heartRate = RingSimHealth.vitals(midnight, 60, midnight + 600, 72, listOf(RingSimHealth.Hour(9, 70, 88, 60)))
        r.ring.setHealth(RingHealth.HEART_RATE, heartRate)
        r.ring.setHealth(RingHealth.HRV, RingSimHealth.hrv(midnight, 60, 0, 0, listOf(RingSimHealth.Hour(2, 300, 410, 120))))
        r.ring.setHealth(RingHealth.ACTIVITY, RingSimHealth.activity(midnight, 60, listOf(RingSimHealth.Slot(6, 1500, 40, 95))))
        r.ring.setHealth(RingHealth.SLEEP, sleepRaw)
        start(r)

        r.driver.reaches(LinkState.Ready)
        testScheduler.advanceTimeBy(5.seconds)

        val s = r.driver.status.value
        assertEquals(80, s.battery)
        assertEquals("2.2.0.0014", s.firmware)
        val d = r.driver.details.value
        assertEquals(RingDiagnosis.Online, d.diagnosis)
        assertEquals(listOf("R1", "SIM001", "603MV1.9.3"), listOf(d.model, d.serial, d.hardware))
        assertTrue(HealthRecord(HealthMetric.HeartRate, day + 9.hours, 1.hours, 70.0, 88.0, 60.0) in r.store.records)
        assertTrue(HealthRecord(HealthMetric.HeartRate, day + 10.minutes, Duration.ZERO, 72.0) in r.store.records)
        assertTrue(HealthRecord(HealthMetric.Hrv, day + 2.hours, 1.hours, 300.0, 410.0, 120.0) in r.store.records)
        assertTrue(HealthRecord(HealthMetric.Steps, day + 1.hours, 10.minutes, 1500.0) in r.store.records)
        assertContentEquals(sleepRaw, r.store.sleep.single().raw)
        // SpO2 and temperature have no record in the sim: nothing stored, nothing guessed.
        assertTrue(r.store.records.none { it.metric == HealthMetric.SpO2 || it.metric == HealthMetric.Temperature })
        assertTrue(r.world.env.log().none { it is SimRecord.Note && "no pairAuth" in it.text })
    }

    @Test
    fun aRingHeldByAnotherCentralIsUnreachableUntilItLetsGo() = runTest {
        val r = rig()
        val official = r.world.central().link(r.ring.addr)
        assertIs<ConnectResult.Connected>(official.connect(ConnectOpts(attempts = 1)))
        start(r)

        r.driver.diagnoses { it is RingDiagnosis.Unreachable }
        official.disconnect()
        r.driver.reaches(LinkState.Ready)
        assertEquals(RingDiagnosis.Online, r.driver.details.value.diagnosis)
        assertEquals(0, r.central.scans)
        assertEquals(listOf(r.ring.addr), r.central.links)
    }

    @Test
    fun anotherAppHoldingTheCommandSessionIsReportedAndRetried() = runTest {
        val r = rig()
        r.ring.holdSession(true)
        start(r)

        r.driver.diagnoses { it == RingDiagnosis.HeldByAnotherApp }
        testScheduler.advanceTimeBy(1.seconds)
        // Waiting to retry, not in setup: Reviving would hold Android's wake lock for as long as the other app.
        assertEquals(LinkState.Recovering, r.driver.status.value.link)
        assertEquals(80, r.driver.status.value.battery, "the standard services answer without a session")

        r.ring.holdSession(false)
        r.driver.reaches(LinkState.Ready, R1Driver.HELD_RETRY + R1Driver.SESSION_TIMEOUT + 1.seconds)
        assertEquals(RingDiagnosis.Online, r.driver.details.value.diagnosis)
    }

    @Test
    fun aRingThatFallsAsleepIsReconnectedAfterMotionWithoutARescan() = runTest {
        val r = rig(RingSimConfig(sleepAfterIdle = 10.minutes, sleepWhileConnected = true))
        start(r)
        r.driver.reaches(LinkState.Ready)

        testScheduler.advanceTimeBy(11.minutes)
        assertTrue(r.ring.isAsleep())
        assertTrue(r.driver.status.value.link != LinkState.Ready)
        testScheduler.advanceTimeBy(5.minutes)
        r.driver.diagnoses { it is RingDiagnosis.Unreachable }

        r.ring.motion()
        r.driver.reaches(LinkState.Ready, R1Driver.RECONNECT_MAX + R1Driver.CONNECT_WINDOW + 10.seconds)
        assertEquals(0, r.central.scans)
        assertEquals(listOf(r.ring.addr), r.central.links)
    }

    @Test
    fun aRingAwakeOnlyBrieflyIsCaughtWhateverTheReconnectPhase() = runTest {
        // The R1's idle timeout is unknown: a ring picked up for a few seconds must find a connect pending,
        // even after the driver has been retrying for a long time. Wakes spread over a whole retry cycle.
        val awake = 12.seconds
        val cycle = R1Driver.CONNECT_WINDOW + R1Driver.RECONNECT_MAX
        for (offset in 0 until cycle.inWholeSeconds.toInt() step 10) {
            val r = rig(RingSimConfig(sleepAfterIdle = awake))
            testScheduler.advanceTimeBy(awake + 1.seconds)
            assertTrue(r.ring.isAsleep())
            val run = start(r)
            testScheduler.advanceTimeBy(10.minutes + offset.seconds)

            r.ring.motion()
            r.driver.reaches(LinkState.Ready, awake)
            run.cancel()
        }
    }

    @Test
    fun aFailingHealthStoreKeepsTheLinkAndStillPublishesRecords() = runTest {
        val r = rig(store = MemoryStore(fail = true))
        val heartRate = RingSimHealth.vitals(0, 0, 0, 0, listOf(RingSimHealth.Hour(1, 60, 70, 50)))
        r.ring.setHealth(RingHealth.HEART_RATE, heartRate)
        start(r)
        r.driver.reaches(LinkState.Ready)

        val record = withTimeout(10.seconds) { r.driver.health.first() }
        assertEquals(HealthMetric.HeartRate, record.metric)
        assertEquals(LinkState.Ready, r.driver.status.value.link)
    }

    @Test
    fun withoutAPairedRingTheDriverReturnsAtOnce() = runTest {
        val world = SimWorld(backgroundScope, testScheduler.timeSource)
        val pairing = object : PairingStore {
            override suspend fun load(): Pairing? = null
            override suspend fun save(pairing: Pairing) {}
            override suspend fun clear() {}
        }
        val driver = R1Driver(world.central(), pairing, MemoryStore())
        driver.run()
        assertEquals(RingDiagnosis.NotPaired, driver.details.value.diagnosis)
        assertEquals(LinkState.Idle, driver.status.value.link)
    }
}
