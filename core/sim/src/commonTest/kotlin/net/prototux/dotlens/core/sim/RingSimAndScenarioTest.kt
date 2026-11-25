package net.prototux.nothingeven.core.sim

import net.prototux.nothingeven.core.link.ReadResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.link.ConnectOpts
import net.prototux.nothingeven.core.link.ConnectResult
import net.prototux.nothingeven.core.link.GattEvent
import net.prototux.nothingeven.core.link.ScanFilter
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class RingSimAndScenarioTest {
    private val quick = ConnectOpts(attempts = 2, retryDelay = 500.milliseconds, attemptTimeout = 1.seconds)

    @Test
    fun ringRefusesASecondCentral() = runTest {
        val world = SimWorld(backgroundScope, testScheduler.timeSource)
        val ring = RingSim(world)
        val official = world.central().link(ring.addr)
        val ours = world.central().link(ring.addr)

        assertIs<ConnectResult.Connected>(official.connect(quick))
        assertIs<ConnectResult.Failed>(ours.connect(quick))
        official.disconnect()
        assertIs<ConnectResult.Connected>(ours.connect(quick))
    }

    @Test
    fun ringServesBatteryAndDeviceInformation() = runTest {
        val world = SimWorld(backgroundScope, testScheduler.timeSource)
        val ring = RingSim(world)
        val link = world.central().link(ring.addr)
        assertIs<ConnectResult.Connected>(link.connect(quick.copy(notify = setOf(RingGatt.BATTERY_LEVEL))))

        assertEquals("2.2.0.0014", (link.read(RingGatt.DIS_FIRMWARE) as ReadResult.Value).bytes.decodeToString())
        ring.setBattery(42)
        testScheduler.runCurrent()
        val notify = link.history().filterIsInstance<GattEvent.Notify>().single()
        assertContentEquals(byteArrayOf(42), notify.bytes)
    }

    @Test
    fun ringSleepsWhenIdleAndWakesOnMotion() = runTest {
        val world = SimWorld(backgroundScope, testScheduler.timeSource)
        val ring = RingSim(world, RingSimConfig(sleepAfterIdle = 30.seconds))
        val link = world.central().link(ring.addr)
        testScheduler.advanceTimeBy(31.seconds)

        assertTrue(ring.isAsleep())
        assertIs<ConnectResult.Failed>(link.connect(quick))
        ring.motion()
        assertIs<ConnectResult.Connected>(link.connect(quick))
    }

    @Test
    fun scanFindsBothLensesOnce() = runTest {
        val world = SimWorld(backgroundScope, testScheduler.timeSource)
        val glasses = GlassesSim(world)
        RingSim(world)
        val found = world.central().scan(ScanFilter(namePrefixes = setOf("Even G2"))).let { flow ->
            val seen = mutableListOf<String>()
            flow.first { a -> seen += a.name.orEmpty(); seen.size == 2 }
            seen
        }
        assertEquals(setOf(glasses.left.name, glasses.right.name), found.toSet())
    }

    @Test
    fun scenarioRunsStepsAtTheirVirtualTimes() = runTest {
        val world = SimWorld(backgroundScope, testScheduler.timeSource)
        val seen = mutableListOf<Long>()
        scenario {
            at(2.seconds, "first") { seen += world.env.now().inWholeMilliseconds }
            after(3.seconds, "second") { seen += world.env.now().inWholeMilliseconds }
            at(1.seconds, "earliest") { seen += world.env.now().inWholeMilliseconds }
        }.run(world)

        assertEquals(listOf(1000L, 2000L, 5000L), seen)
        assertEquals(3, world.env.log().count { it is SimRecord.Note && it.text.startsWith("scenario:") })
    }
}
