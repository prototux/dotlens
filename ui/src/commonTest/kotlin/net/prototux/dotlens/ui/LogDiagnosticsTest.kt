package net.prototux.nothingeven.ui

import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.TracedFrame
import net.prototux.nothingeven.ui.graph.live.FrameTraceBuffer
import net.prototux.nothingeven.ui.graph.live.LogDiagnostics
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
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
    fun frequentMetricsAreCountedButLoggedOncePerMinuteWithASummary() {
        // Hardware test 1: 500 lines were mostly AckLatency/UnmatchedAck/BadTick, and the evidence fell out.
        var now = Instant.fromEpochSeconds(0)
        val d = LogDiagnostics(clock = object : kotlin.time.Clock {
            override fun now() = now
        })
        repeat(50) { d.append("metric AckLatency(link=R, latency=80ms)") }
        repeat(10) { d.append("metric UnmatchedAck(link=R, key=32804)") }
        d.append("metric Recovery(link=L, cause=ProbeFailed)")
        d.append("[Left] Probing -> Recovering")
        assertEquals(mapOf("AckLatency" to 50, "UnmatchedAck" to 10, "Recovery" to 1), d.metrics.value, "every one counted")
        assertEquals(4, d.log.value.size, "first AckLatency, first UnmatchedAck, Recovery, the state line")

        now += 61.seconds
        d.append("metric AckLatency(link=R, latency=81ms)")
        val texts = d.log.value.map { it.text }
        assertTrue(texts[4].startsWith("metrics not logged one by one in the last 61 s"), texts[4])
        assertTrue("AckLatency 49, UnmatchedAck 9" in texts[4], texts[4])
        assertEquals("metric AckLatency(link=R, latency=81ms)", texts[5], "a new window keeps the first again")
    }

    @Test
    fun theFrameTraceIsOffByDefaultAndForgetsWhenTurnedOff() {
        val d = LogDiagnostics()
        val frame = TracedFrame(Instant.fromEpochSeconds(1), Lens.Left, outgoing = true, sid = 0x80, flags = 0x20, msgId = 7, raw = byteArrayOf(8, 0x0e))
        d.frameTrace.record(frame)
        assertNull(d.frameTrace.jsonl(), "off: nothing kept")
        d.setFrameTrace(true)
        assertTrue(d.frameTraceOn.value)
        d.frameTrace.record(frame)
        assertEquals(
            "{\"at\":\"1970-01-01T00:00:01Z\",\"lens\":\"Left\",\"dir\":\"out\",\"sid\":128,\"flags\":32,\"msgId\":7,\"raw\":\"080e\"}\n",
            d.frameTrace.jsonl(),
        )
        d.setFrameTrace(false)
        assertNull(d.frameTrace.jsonl())
    }

    @Test
    fun theFrameTraceKeepsTheLastFramesPerLens() {
        val trace = FrameTraceBuffer(perLens = 3).apply { set(true) }
        repeat(5) { i -> trace.record(TracedFrame(Instant.fromEpochSeconds(i.toLong()), Lens.Right, false, 1, 0, i, ByteArray(0))) }
        trace.record(TracedFrame(Instant.fromEpochSeconds(9), Lens.Left, false, 1, 0, 9, ByteArray(0)))
        assertEquals(4, trace.size())
        assertTrue(trace.jsonl()!!.lines().first().contains("\"msgId\":2"))
    }

    @Test
    fun metricNames() {
        assertEquals("AckLatency", LogDiagnostics.metricName("metric AckLatency(link=R, latency=120ms)"))
        assertNull(LogDiagnostics.metricName("G2: nothing paired, not connecting"))
        assertNull(LogDiagnostics.metricName("metric "))
    }
}
