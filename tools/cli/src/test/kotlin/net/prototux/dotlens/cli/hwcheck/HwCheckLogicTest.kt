package net.prototux.nothingeven.cli.hwcheck

import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import net.prototux.nothingeven.core.link.LinkId
import net.prototux.nothingeven.core.link.LinkMetric
import net.prototux.nothingeven.core.link.Phy
import net.prototux.nothingeven.core.link.RecoveryCause

class HwCheckOptionsTest {
    @Test
    fun noArgumentsGiveTheTenMinuteCheck() {
        val o = HwCheckOptions.parse(emptyList())!!
        assertEquals(10.minutes, o.hold)
        assertEquals(20.seconds, o.scan)
        assertNull(o.out)
    }

    @Test
    fun everyOptionIsRead() {
        val o = HwCheckOptions.parse(listOf("--hold", "60", "--scan", "30", "--rescan", "--adapter", "hci1", "--out", "r.json", "-v"))!!
        assertEquals(HwCheckOptions(hold = 60.minutes, scan = 30.seconds, rescan = true, adapter = "hci1", out = Paths.get("r.json"), verbose = true), o)
    }

    @Test
    fun missingOrOutOfRangeValuesAndUnknownFlagsAreRefused() {
        listOf(
            listOf("--hold"), listOf("--hold", "0"), listOf("--hold", "601"), listOf("--hold", "ten"),
            listOf("--scan", "2"), listOf("--adapter", "/org/bluez/hci0"), listOf("--out", "--rescan"), listOf("--loop"),
        ).forEach { assertNull(HwCheckOptions.parse(it), "$it") }
    }
}

class ScrubTest {
    @Test
    fun addressesKeepOnlyTheirLastTwoBytes() {
        assertEquals("left XX:XX:XX:XX:DE:7F, right XX:XX:XX:XX:DE:80", Scrub.text("left 02:00:00:D4:DE:7F, right 02:00:00:d4:de:80"))
    }

    @Test
    fun blueZObjectPathsAreScrubbedToo() {
        assertEquals("/org/bluez/hci0/dev_XX:XX:XX:XX:DE:80", Scrub.text("/org/bluez/hci0/dev_02_00_00_D4_DE_80"))
    }

    @Test
    fun theMacTailOfALensNameIsMasked() {
        assertEquals("Even G2_32_L_XXDE7F", Scrub.text("Even G2_32_L_D4DE7F"))
    }

    @Test
    fun timesVersionsAndShortHexAreLeftAlone() {
        val text = "2026-11-22T10:15:30Z fw 2.4.1 sid 0d-20 key 12:34:56"
        assertEquals(text, Scrub.text(text))
    }
}

class LinkSummaryTest {
    private val l = LinkId("L")
    private val r = LinkId("R")

    @Test
    fun nearestRankPercentiles() {
        val sorted = (1L..20L).toList()
        assertEquals(10L, LinkSummary.percentile(sorted, 50.0))
        assertEquals(19L, LinkSummary.percentile(sorted, 95.0))
        assertEquals(7L, LinkSummary.percentile(listOf(7L), 95.0))
        assertNull(LinkSummary.percentile(emptyList(), 50.0))
    }

    @Test
    fun eachLensIsSummarisedFromItsOwnMetrics() {
        val metrics = listOf(
            LinkMetric.MtuNegotiated(r, 247),
            LinkMetric.PhyObserved(r, Phy.Le2M, Phy.Le2M),
            LinkMetric.AckLatency(r, 120.milliseconds),
            LinkMetric.AckLatency(r, 80.milliseconds),
            LinkMetric.AckLatency(l, 300.milliseconds),
            LinkMetric.BadTick(r, 2),
            LinkMetric.BadTick(r, 1),
            LinkMetric.Recovery(r, RecoveryCause.LinkLost),
            LinkMetric.Reconnected(r, 4200.milliseconds),
        ).map { TimedMetric(1.seconds, it) }

        val (left, right) = LinkSummary.of(metrics)

        assertEquals("Left", left.lens)
        assertEquals(1, left.acks)
        assertEquals("Right", right.lens)
        assertEquals(247, right.mtu)
        assertEquals("Le2M/Le2M", right.phy)
        assertEquals(80L, right.ackP50Ms)
        assertEquals(120L, right.ackMaxMs)
        assertEquals(2, right.worstBadTicks)
        assertEquals(mapOf("LinkLost" to 1), right.recoveries)
        assertEquals(listOf(4200L), right.reconnectsMs)
    }
}

class VerdictTest {
    private fun ok(name: String) = StepResult(name, StepOutcome.Ok, 0.seconds)

    @Test
    fun everyStepOkPasses() {
        assertEquals(CheckResult.Pass to emptyList<String>(), Verdict.of(Steps.ALL.map(::ok)))
    }

    @Test
    fun aFailedStepFailsAndSaysWhy() {
        val steps = Steps.ALL.map { if (it == Steps.CALENDAR) StepResult(it, StepOutcome.Failed, 0.seconds, "not seen") else ok(it) }
        assertEquals(CheckResult.Fail to listOf("calendar: not seen"), Verdict.of(steps))
    }

    @Test
    fun skippedOrUnreachedStepsAreIncomplete() {
        val steps = listOf(ok(Steps.BLUETOOTH), ok(Steps.GLASSES), ok(Steps.CONNECT), StepResult(Steps.ALLOW_LIST, StepOutcome.Skipped, 0.seconds))
        val (result, reasons) = Verdict.of(steps)
        assertEquals(CheckResult.Incomplete, result)
        assertTrue("notification after the hold: not reached" in reasons, "$reasons")
        assertTrue("notification allow-list: skipped" in reasons, "$reasons")
    }

    private val ready = mapOf("Left" to "Ready", "Right" to "Ready")

    @Test
    fun aQuietHoldPasses() {
        val h = Verdict.hold(0.seconds, 10.minutes, 10.minutes, 0, emptyList(), walkTest = false, endStates = ready)
        assertEquals(StepOutcome.Ok, h.outcome)
        assertEquals("held 10:00, 0 recoveries", h.detail)
    }

    @Test
    fun aRecoveryNobodyPlannedFailsTheHold() {
        val h = Verdict.hold(0.seconds, 10.minutes, 10.minutes, 1, listOf(3.seconds), walkTest = false, endStates = ready)
        assertEquals(StepOutcome.Failed, h.outcome)
        assertTrue(h.detail!!.startsWith("1 unplanned recovery"), h.detail)
    }

    @Test
    fun aWalkTestAllowsRecoveriesButNotASlowReconnect() {
        val fast = Verdict.hold(0.seconds, 10.minutes, 10.minutes, 2, listOf(3.seconds, 9.seconds), walkTest = true, endStates = ready)
        assertEquals(StepOutcome.Ok, fast.outcome, fast.detail)
        val slow = Verdict.hold(0.seconds, 10.minutes, 10.minutes, 1, listOf(16.seconds), walkTest = true, endStates = ready)
        assertEquals(StepOutcome.Failed, slow.outcome)
        assertTrue("a reconnect took 16.0 s (limit 15.0 s)" in slow.detail!!, slow.detail)
    }

    @Test
    fun aLensNotReadyAtTheEndOrAnErrorFailsTheHold() {
        val h = Verdict.hold(0.seconds, 10.minutes, 4.minutes, 0, emptyList(), walkTest = false, endStates = mapOf("Left" to "Error", "Right" to "Ready"))
        assertEquals(StepOutcome.Failed, h.outcome)
        assertTrue("stopped after 4:00 of 10:00" in h.detail!!, h.detail)
        assertTrue("at the end: Left Error" in h.detail!!, h.detail)
    }
}

class LinkRecorderTest {
    @Test
    fun theDriversTransitionLinesAreParsedWithTheirReason() {
        assertEquals(
            Transition(2.seconds, "Right", "Ready", "Recovering", "link lost"),
            LinkRecorder.parseTransition(2.seconds, "[Right] Ready -> Recovering: link lost"),
        )
        assertEquals(Transition(1.seconds, "Left", "Reviving", "Ready", null), LinkRecorder.parseTransition(1.seconds, "[Left] Reviving -> Ready"))
        assertNull(LinkRecorder.parseTransition(1.seconds, "R1: health metric 6: not decoded"))
    }
}

class ReportAndPromptTest {
    @Test
    fun theReportIsScrubbedAndNamesItsFormat() {
        val report = HwCheckReport(
            createdAt = Instant.parse("2026-11-22T10:00:00Z"),
            options = HwCheckOptions(),
            walkTest = false,
            host = mapOf("os" to "Linux"),
            glasses = GlassesFacts("32", "scan", "02:00:00:D4:DE:7F", "02:00:00:D4:DE:80", firmware = mapOf("Left" to "2.4.1")),
            steps = listOf(StepResult(Steps.CONNECT, StepOutcome.Failed, 3.seconds, "dev_02_00_00_D4_DE_80 refused")),
            links = emptyList(),
            transitions = listOf(Transition(1.seconds, "Right", "Idle", "Connecting", null)),
            unknownFrames = mapOf("0d cmd 32" to 2),
            result = CheckResult.Fail,
            reasons = listOf("connect: refused"),
        ).toJson()

        assertTrue("\"format\": \"nothingeven-hwcheck/1\"" in report, report)
        assertTrue("\"result\": \"fail\"" in report, report)
        assertTrue("XX:XX:XX:XX:DE:7F" in report && "XX:XX:XX:XX:DE:80 refused" in report, report)
        assertTrue("A4:DE" !in report && "A4_DE" !in report, report)
        assertTrue("\"2.4.1\"" in report, report)
    }

    @Test
    fun answersAreReadLeniently() {
        assertEquals(Answer.Yes, Answer.parse(" Y "))
        assertEquals(Answer.No, Answer.parse("no"))
        assertEquals(Answer.Skipped, Answer.parse("s"))
        assertEquals(Answer.Skipped, Answer.parse(null))
        assertNull(Answer.parse("maybe"))
    }

    @Test
    fun theConsoleAsksAgainUntilTheAnswerIsUnderstood() {
        val out = ByteArrayOutputStream()
        val prompter = ConsolePrompter("maybe\nyes\n".reader().buffered(), PrintStream(out, true))
        assertEquals(Answer.Yes, prompter.confirm("Seen?"))
        assertTrue("Please type y, n or s." in out.toString())
        assertEquals(Answer.Skipped, prompter.confirm("Seen again?"), "end of input skips instead of hanging")
    }
}
