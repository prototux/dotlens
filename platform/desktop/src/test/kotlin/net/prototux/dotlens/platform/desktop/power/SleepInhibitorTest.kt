package net.prototux.nothingeven.platform.desktop.power

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class SleepInhibitorTest {
    @Test
    fun holdsOneLockAndReleasesIt() {
        var taken = 0
        var closed = 0
        val inhibitor = SleepInhibitor { taken++; AutoCloseable { closed++ } }

        assertEquals(InhibitStatus.Released, inhibitor.release())
        assertEquals(InhibitStatus.Held, inhibitor.acquire("glasses connected"))
        assertEquals(InhibitStatus.Held, inhibitor.acquire("glasses connected"))
        assertEquals(1, taken)
        assertEquals(InhibitStatus.Released, inhibitor.release())
        assertEquals(InhibitStatus.Released, inhibitor.release())
        assertEquals(1, closed)
    }

    @Test
    fun failuresAreStatusesNotExceptions() {
        val refused = SleepInhibitor { throw InhibitException("Access denied") }
        assertEquals(InhibitStatus.Unavailable("Access denied"), refused.acquire("x"))

        val stuck = SleepInhibitor { AutoCloseable { throw InhibitException("cannot close fd 42") } }
        stuck.acquire("x")
        assertIs<InhibitStatus.Unavailable>(stuck.release())
        assertEquals(InhibitStatus.Released, stuck.release(), "a lock that failed to close is not retried")
    }
}
