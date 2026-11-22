package net.prototux.nothingeven.desktop

import net.prototux.nothingeven.ui.graph.BackendMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class DesktopOptionsTest {
    @Test
    fun parsesFlags() {
        assertEquals(DesktopOptions(), DesktopOptions.parse(emptyArray()))
        assertEquals(DesktopOptions(mode = BackendMode.Simulator, verbose = true), DesktopOptions.parse(arrayOf("--sim", "-v")))
        assertEquals(true, DesktopOptions.parse(arrayOf("--help"))?.help)
        assertNull(DesktopOptions.parse(arrayOf("--sim", "--bogus")))
    }
}

class DesktopDiagnosticsTest {
    @Test
    fun countsMetricLinesAndCapsTheLog() {
        val d = DesktopDiagnostics(clock = object : kotlin.time.Clock {
            override fun now() = Instant.fromEpochSeconds(0)
        })
        d.append("metric BadTick(link=R, consecutive=1)")
        d.append("metric BadTick(link=R, consecutive=2)")
        d.append("metric Recovery(link=L, cause=LinkLost)")
        d.append("[Right] Ready -> Probing")
        repeat(DesktopDiagnostics.MAX_LINES) { d.append("line $it") }

        assertEquals(mapOf("BadTick" to 2, "Recovery" to 1), d.metrics.value)
        assertEquals(DesktopDiagnostics.MAX_LINES, d.log.value.size)
        assertEquals("line ${DesktopDiagnostics.MAX_LINES - 1}", d.log.value.last().text)

        d.clear()
        assertEquals(emptyMap(), d.metrics.value)
        assertEquals(emptyList(), d.log.value)
    }

    @Test
    fun metricNames() {
        assertEquals("AckLatency", DesktopDiagnostics.metricName("metric AckLatency(link=R, latency=120ms)"))
        assertNull(DesktopDiagnostics.metricName("G2: nothing paired, not connecting"))
        assertNull(DesktopDiagnostics.metricName("metric "))
    }
}
