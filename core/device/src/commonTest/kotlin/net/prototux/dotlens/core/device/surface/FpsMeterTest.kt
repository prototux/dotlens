package net.prototux.nothingeven.core.device.surface

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class FpsMeterTest {
    @Test
    fun theMeterCountsFramesOverItsWindow() = runTest {
        val meter = FpsMeter(testScheduler.timeSource, 2.seconds)
        repeat(20) {
            delay(250.milliseconds)
            meter.frame()
        }
        assertEquals(4.0, meter.fps(), 0.01)
        delay(3.seconds)
        assertEquals(0.0, meter.fps())
    }

    @Test
    fun beforeAFullWindowTheRateIsOverTheTimeSoFar() = runTest {
        val meter = FpsMeter(testScheduler.timeSource, 5.seconds)
        repeat(2) {
            delay(500.milliseconds)
            meter.frame()
        }
        assertEquals(2.0, meter.fps(), 0.01)
    }
}
