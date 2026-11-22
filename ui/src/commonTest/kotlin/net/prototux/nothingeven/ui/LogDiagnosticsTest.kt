package net.prototux.nothingeven.ui

import net.prototux.nothingeven.ui.graph.live.LogDiagnostics
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class LogDiagnosticsTest {
    @Test
    fun countsMetricLinesAndCapsTheLog() {
        val d = LogDiagnostics(clock = object : kotlin.time.Clock {
            override fun now() = Instant.fromEpochSeconds(0)
        })
        d.append("metric BadTick(link=R, consecutive=1)")
        d.append("metric BadTick(link=R, consecutive=2)")
        d.append("metric Recovery(link=L, cause=LinkLost)")
        d.append("[Right] Ready -> Probing")
        repeat(LogDiagnostics.MAX_LINES) { d.append("line $it") }

        assertEquals(mapOf("BadTick" to 2, "Recovery" to 1), d.metrics.value)
        assertEquals(LogDiagnostics.MAX_LINES, d.log.value.size)
        assertEquals("line ${LogDiagnostics.MAX_LINES - 1}", d.log.value.last().text)

        d.clear()
        assertEquals(emptyMap(), d.metrics.value)
        assertEquals(emptyList(), d.log.value)
    }

    @Test
    fun metricNames() {
        assertEquals("AckLatency", LogDiagnostics.metricName("metric AckLatency(link=R, latency=120ms)"))
        assertNull(LogDiagnostics.metricName("G2: nothing paired, not connecting"))
        assertNull(LogDiagnostics.metricName("metric "))
    }
}
