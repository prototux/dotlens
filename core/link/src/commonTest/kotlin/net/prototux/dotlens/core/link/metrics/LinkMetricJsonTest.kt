package net.prototux.nothingeven.core.link.metrics

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.link.CharId
import net.prototux.nothingeven.core.link.LinkId
import net.prototux.nothingeven.core.link.LinkMetric
import net.prototux.nothingeven.core.link.Phy
import net.prototux.nothingeven.core.link.RecoveryCause
import net.prototux.nothingeven.core.link.WriteStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.uuid.Uuid

@OptIn(ExperimentalCoroutinesApi::class)
class LinkMetricJsonTest {
    private val at = Instant.parse("2026-11-22T10:00:00Z")
    private val r = LinkId("R")
    private fun line(m: LinkMetric) = LinkMetricJson.line(at, "g2", m)

    @Test
    fun everyMetricIsOneFlatJsonLine() {
        val head = """{"v":1,"at":"2026-11-22T10:00:00Z","device":"g2","link":"R","metric":"""
        assertEquals("$head\"AckLatency\",\"latencyMs\":54}", line(LinkMetric.AckLatency(r, 54.milliseconds)))
        assertEquals("$head\"MtuNegotiated\",\"mtu\":247}", line(LinkMetric.MtuNegotiated(r, 247)))
        assertEquals("$head\"PhyObserved\",\"tx\":\"Le1M\",\"rx\":\"Le2M\"}", line(LinkMetric.PhyObserved(r, Phy.Le1M, Phy.Le2M)))
        assertEquals("$head\"UnmatchedAck\",\"key\":57345}", line(LinkMetric.UnmatchedAck(r, 0xE001)))
        assertEquals("$head\"BadTick\",\"consecutive\":3}", line(LinkMetric.BadTick(r, 3)))
        assertEquals("$head\"Recovery\",\"cause\":\"ProbeFailed\"}", line(LinkMetric.Recovery(r, RecoveryCause.ProbeFailed)))
        assertEquals("$head\"Reconnected\",\"downtimeMs\":12500}", line(LinkMetric.Reconnected(r, 12.5.seconds)))
    }

    @Test
    fun writeFailuresCarryTheirDetailsEscaped() {
        val failed = line(LinkMetric.WriteFailed(r, WriteStatus.Failed(133, "GATT_ERROR \"busy\"\n\\x\u0001")))
        assertTrue(failed.endsWith(""""metric":"WriteFailed","status":"Failed","code":133,"detail":"GATT_ERROR \"busy\"\n\\x\u0001"}"""), failed)
        assertTrue('\n' !in failed, "one line per metric")

        val ch = CharId(Uuid.parse("bae80001-4f05-4503-8e65-3af1f7329d1f"), Uuid.parse("bae80012-4f05-4503-8e65-3af1f7329d1f"))
        assertTrue(line(LinkMetric.WriteFailed(r, WriteStatus.UnknownCharacteristic(ch))).endsWith(""""characteristic":"bae80012-4f05-4503-8e65-3af1f7329d1f"}"""))
        assertTrue(line(LinkMetric.WriteFailed(r, WriteStatus.TooLong(300, 244))).endsWith(""""status":"TooLong","size":300,"max":244}"""))
        assertTrue(line(LinkMetric.WriteFailed(r, WriteStatus.Failed(null, "x"))).endsWith(""""status":"Failed","detail":"x"}"""))
    }

    @Test
    fun theRecorderNeverBlocksAndDrainsInOrder() = runTest {
        val clock = object : Clock {
            override fun now() = at
        }
        val recorder = LinkMetricRecorder(clock, capacity = 3)
        // Nobody drains yet: the oldest lines give way, record() never suspends or throws.
        repeat(5) { recorder.sink("g2")(LinkMetric.BadTick(r, it + 1)) }
        val written = mutableListOf<List<String>>()
        val drain = launch { recorder.drainTo { written += it } }
        runCurrent()
        assertEquals(listOf(listOf(3, 4, 5)), written.map { batch -> batch.map { it.substringAfter("\"consecutive\":").trimEnd('}').toInt() } })
        recorder.record("r1", LinkMetric.Recovery(LinkId("ring"), RecoveryCause.LinkLost))
        runCurrent()
        assertTrue(written.last().single().contains(""""device":"r1","link":"ring""""))
        drain.cancel()
    }
}
