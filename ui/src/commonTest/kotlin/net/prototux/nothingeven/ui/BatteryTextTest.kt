package net.prototux.nothingeven.ui

import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.ui.common.localTime
import net.prototux.nothingeven.ui.common.wallClock
import net.prototux.nothingeven.ui.home.BatteryText
import net.prototux.nothingeven.ui.home.Connection
import net.prototux.nothingeven.ui.home.LensUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class BatteryTextTest {
    @Test
    fun eachLensGetsItsOwnPlainLine() {
        val left = LensUi(Lens.Left, null, Connection.Connected, null, null)
        val right = LensUi(Lens.Right, LinkState.Ready, Connection.Connected, 90, "2.1.0")
        assertEquals("Left lens: battery not reported yet, connected", BatteryText.lens(left))
        assertEquals("Right lens: 90 %, connected", BatteryText.lens(right))
    }

    @Test
    fun aMissingLevelIsADashOnScreenAndWordsForScreenReaders() {
        assertEquals("—", BatteryText.figure(null))
        assertEquals("85 %", BatteryText.figure(85))
        assertEquals("Ring battery not reported yet", BatteryText.spoken("Ring", null))
        assertEquals("Ring battery 85 percent", BatteryText.spoken("Ring", 85))
    }

    @Test
    fun chargingAndTheCaseAreOneLineOrNothing() {
        assertNull(BatteryText.extras(null, false, null))
        assertEquals("Charging · In the case, case battery 40 %", BatteryText.extras(true, true, 40))
    }

    @Test
    fun timesAreLocalNeverIso() {
        val now = Instant.fromEpochSeconds(1_800_000_000)
        val earlier = now - 5.minutes
        assertEquals(wallClock(earlier).time, localTime(earlier, now))
        val lastWeek = now - 7.days
        val shown = localTime(lastWeek, now)
        assertEquals("${wallClock(lastWeek).date} ${wallClock(lastWeek).time}", shown)
        assertFalse('T' in shown || "UTC" in shown || 'Z' in shown)
    }
}
