package net.prototux.nothingeven.cli.hwcheck

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.ZoneId
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.nothingeven.core.device.CalendarItem
import net.prototux.nothingeven.core.device.DashboardPort
import net.prototux.nothingeven.core.device.DashboardWidget
import net.prototux.nothingeven.core.device.GlassesNotification
import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.NotificationApp
import net.prototux.nothingeven.core.device.NotificationPort
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.device.PairingStore
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.link.BleCentral
import net.prototux.nothingeven.core.link.LinkMetric
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.device.g2.G2Driver
import net.prototux.nothingeven.device.g2.G2DriverConfig

/**
 * `ne hwcheck`: the guided link check of PLAN H1 on this computer's Bluetooth. Picks the glasses (saved pairing
 * or a scan), connects both lenses with the app's real G2 driver, pushes a notification and a dashboard calendar
 * item and asks the wearer whether they show, holds the link for [HwCheckOptions.hold], pushes a second
 * notification, and writes a scrubbed JSON report ([HwCheckReport]) after every step, so a check stopped with
 * Ctrl-C still leaves what it measured. Exit code: 0 pass, 1 fail or incomplete, 2 Bluetooth or glasses not found.
 *
 * The prompts block on the terminal, so they run on [Dispatchers.IO] and the driver on [Dispatchers.Default]:
 * a wearer taking their time to answer must not stall the heartbeats.
 */
class HwCheck(
    private val options: HwCheckOptions,
    private val prompter: Prompter,
    private val openCentral: () -> BleCentral,
    /** The desktop app's pairing.json; null when there is none to read or update. */
    private val saved: PairingStore?,
    private val reportFile: Path,
    private val clock: Clock = Clock.System,
) {
    private val recorder = LinkRecorder(echo = { if (options.verbose) prompter.say("  $it") })
    private val steps = mutableListOf<StepResult>()
    private var glasses: GlassesFacts? = null
    private var driver: G2Driver? = null
    private var walkTest = false

    suspend fun check(): Int {
        intro()
        val central = openBluetooth() ?: return finish(EXIT_SETUP)
        val found = findGlasses(central) ?: return finish(EXIT_SETUP)
        coroutineScope {
            val d = G2Driver(central, FixedPairing(found.pairing), recorder.unknownLog, driverConfig())
            driver = d
            val job = launch(Dispatchers.Default) { d.run() }
            try {
                runChecks(d)
            } finally {
                job.cancelAndJoin()
            }
        }
        return finish()
    }

    private fun intro() {
        prompter.say(
            """
            |ne hwcheck: a guided check of the G2 link over this computer's Bluetooth.
            |Before you start:
            |  1. Force-stop the official Even app on your phone, or turn the phone's Bluetooth off:
            |     each lens talks to one device at a time.
            |  2. Quit the NothingEven desktop app, and stop the NothingEven phone app (or its Bluetooth).
            |  3. Glasses charged, out of the case, within 2 m of this computer.
            |It takes about ${Verdict.clock(options.hold + 3.minutes)} (min:s). Answer y (yes), n (no) or s (skip).
            |The report is saved to $reportFile after every step.
            """.trimMargin(),
        )
        prompter.pause("Ready?")
    }

    private fun openBluetooth(): BleCentral? = try {
        openCentral().also { record(Steps.BLUETOOTH, StepOutcome.Ok, "BlueZ reachable") }
    } catch (e: Exception) {
        record(Steps.BLUETOOTH, StepOutcome.Failed, "Bluetooth unavailable: ${e.message ?: e::class.simpleName}. Is bluetoothd running and the adapter on?")
        null
    }

    private suspend fun findGlasses(central: BleCentral): Found.Glasses? {
        val previous = if (options.rescan) null else loadSaved()
        val finder = GlassesFinder(central, prompter, options.scan, clock)
        val found = when (val f = finder.fromSaved(previous) ?: finder.scan()) {
            is Found.Glasses -> f
            is Found.None -> {
                record(Steps.GLASSES, StepOutcome.Failed, f.reason)
                return null
            }
        }
        glasses = found.facts
        record(Steps.GLASSES, StepOutcome.Ok, "from ${found.facts.source}")
        if (found.facts.source == "scan") offerToSave(found.pairing.copy(ring = previous?.ring))
        return found
    }

    private suspend fun loadSaved(): Pairing? = try {
        saved?.load()
    } catch (e: IOException) {
        prompter.say("The desktop app's pairing could not be read (${e.message}); scanning instead.")
        null
    }

    private suspend fun offerToSave(pairing: Pairing) {
        val store = saved ?: return
        if (prompter.confirm("Save these glasses for the NothingEven desktop app too (replaces its saved glasses)?") != Answer.Yes) return
        try {
            store.save(pairing)
            prompter.say("Saved.")
        } catch (e: IOException) {
            prompter.say("Could not save the pairing: ${e.message}. The check goes on.")
        }
    }

    private suspend fun runChecks(d: G2Driver) {
        if (!connect(d)) return
        allowList(d)
        notification(d, Steps.NOTIFICATION, 1)
        calendar(d)
        hold(d)
        notification(d, Steps.NOTIFICATION_AFTER, 2)
    }

    private suspend fun connect(d: G2Driver): Boolean {
        val started = recorder.elapsed()
        prompter.say("Connecting to both lenses (up to ${options.connectTimeout.inWholeSeconds} s)...")
        val status = withTimeoutOrNull(options.connectTimeout) { d.status.first { bothReady(it) || anyError(it) } }
        if (status != null && bothReady(status)) {
            record(Steps.CONNECT, StepOutcome.Ok, readyTimes(started))
            return true
        }
        val waited = Verdict.clock(recorder.elapsed() - started)
        record(Steps.CONNECT, StepOutcome.Failed, "not ready after $waited: ${states(d.status.value)}; ${lastReasons()}")
        return false
    }

    private suspend fun allowList(d: G2Driver) {
        prompter.say("Setting the glasses' notification allow-list to this check (the app sets yours again when it connects).")
        val port = d.port(NotificationPort) ?: return record(Steps.ALLOW_LIST, StepOutcome.Failed, "the driver has no notification port")
        val r = port.setAllowed(listOf(NotificationApp(APP_ID, APP_NAME, enabled = true)))
        record(Steps.ALLOW_LIST, if (r == PortResult.Ok) StepOutcome.Ok else StepOutcome.Failed, describe(r))
    }

    private suspend fun notification(d: G2Driver, step: String, n: Int) {
        val port = d.port(NotificationPort) ?: return record(step, StepOutcome.Failed, "the driver has no notification port")
        val title = "hwcheck $n"
        val r = port.notify(GlassesNotification(n.toLong(), APP_ID, APP_NAME, title, "NothingEven link check, message $n.", clock.now()))
        if (r != PortResult.Ok) return record(step, StepOutcome.Failed, "not sent: ${describe(r)}")
        answered(step, ask("Do you see a notification \"$title\" from $APP_NAME on the glasses?"))
    }

    private suspend fun calendar(d: G2Driver) {
        val port = d.port(DashboardPort) ?: return record(Steps.CALENDAR, StepOutcome.Failed, "the driver has no dashboard port")
        val now = clock.now()
        val title = "hwcheck " + java.time.Instant.ofEpochSecond(now.epochSeconds).atZone(ZoneId.systemDefault()).toLocalTime().withNano(0)
        val start = now + 30.minutes
        val r = port.push(listOf(DashboardWidget.Calendar(listOf(CalendarItem(title, start, start + 30.minutes, APP_NAME)))))
        if (r != PortResult.Ok) return record(Steps.CALENDAR, StepOutcome.Failed, "not sent: ${describe(r)}")
        answered(Steps.CALENDAR, ask("Open the dashboard on the glasses (look up, or your dashboard gesture). Do you see the event \"$title\"?"))
    }

    private suspend fun hold(d: G2Driver) {
        walkTest = ask("During the hold, will you walk out of range and back, to test recovery?") == Answer.Yes
        prompter.say("Holding the link for ${Verdict.clock(options.hold)}. Ctrl-C stops; the report so far is kept.")
        val holdStart = recorder.elapsed()
        var held = Duration.ZERO
        var errored = false
        while (held < options.hold) {
            val wait = minOf(options.statusEvery, options.hold - held)
            errored = withTimeoutOrNull(wait) { d.status.first { anyError(it) } } != null
            held = recorder.elapsed() - holdStart
            if (errored) break
            prompter.say("[${Verdict.clock(held)} / ${Verdict.clock(options.hold)}] ${states(d.status.value)}; recoveries ${recorder.recoveriesSince(holdStart)}")
            writeReport()
        }
        val during = recorder.metrics().filter { it.at >= holdStart }.map { it.metric }
        val result = Verdict.hold(
            at = recorder.elapsed(),
            planned = options.hold,
            held = if (errored) held else options.hold,
            recoveries = during.count { it is LinkMetric.Recovery },
            reconnects = during.filterIsInstance<LinkMetric.Reconnected>().map { it.downtime },
            walkTest = walkTest,
            endStates = Lens.entries.associate { it.name to (d.status.value.links[it] ?: LinkState.Idle).name },
        )
        record(result.name, result.outcome, result.detail.orEmpty())
    }

    private suspend fun ask(question: String): Answer = withContext(Dispatchers.IO) { prompter.confirm(question) }

    private fun answered(step: String, a: Answer) = when (a) {
        Answer.Yes -> record(step, StepOutcome.Ok, "seen on the glasses")
        Answer.No -> record(step, StepOutcome.Failed, "acknowledged by the glasses but not seen")
        Answer.Skipped -> record(step, StepOutcome.Skipped, "sent and acknowledged; not confirmed")
    }

    private fun record(name: String, outcome: StepOutcome, detail: String) {
        steps += StepResult(name, outcome, recorder.elapsed(), detail)
        prompter.say("${outcome.name.lowercase().padEnd(7)} $name: $detail")
        writeReport()
    }

    private fun readyTimes(since: Duration): String = Lens.entries.joinToString(", ") { lens ->
        val t = recorder.transitions().firstOrNull { it.lens == lens.name && it.to == LinkState.Ready.name && it.at >= since }
        "${lens.name.lowercase()} ready after " + (t?.let { "%.1f s".format(java.util.Locale.ROOT, (it.at - since).inWholeMilliseconds / 1000.0) } ?: "?")
    }

    private fun lastReasons(): String = Lens.entries.joinToString("; ") { lens ->
        val t = recorder.transitions().lastOrNull { it.lens == lens.name && it.reason != null }
        "${lens.name.lowercase()}: ${t?.reason ?: "no reason logged"}"
    }

    private fun finish(setupExit: Int? = null): Int {
        val (result, reasons) = writeReport()
        prompter.say("\nResult: ${result.name.uppercase()}")
        reasons.forEach { prompter.say("  - $it") }
        prompter.say("Report: $reportFile (addresses shortened; attach it to the test sheet)")
        return setupExit ?: if (result == CheckResult.Pass) 0 else 1
    }

    /** Writes the report as it stands (replacing the previous one) and returns its verdict. */
    private fun writeReport(): Pair<CheckResult, List<String>> {
        val verdict = Verdict.of(steps)
        val report = HwCheckReport(
            createdAt = clock.now(),
            options = options,
            walkTest = walkTest,
            host = mapOf("os" to "${System.getProperty("os.name")} ${System.getProperty("os.version")}", "java" to System.getProperty("java.version")),
            glasses = glasses?.withStatus(driver?.status?.value),
            steps = steps.toList(),
            links = LinkSummary.of(recorder.metrics()),
            transitions = recorder.transitions(),
            unknownFrames = recorder.unknownFrames(),
            result = verdict.first,
            reasons = verdict.second,
        )
        try {
            reportFile.toAbsolutePath().parent?.let { Files.createDirectories(it) }
            val tmp = reportFile.resolveSibling("${reportFile.fileName}.tmp")
            Files.writeString(tmp, report.toJson())
            Files.move(tmp, reportFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (e: IOException) {
            prompter.say("Could not write the report to $reportFile: ${e.message}")
        }
        return verdict
    }

    private fun driverConfig() = G2DriverConfig(
        utcOffset = { at -> ZoneId.systemDefault().rules.getOffset(java.time.Instant.ofEpochSecond(at.epochSeconds)).totalSeconds.seconds },
        log = recorder::log,
        metrics = recorder::metric,
    )

    /** The pairing under test; the driver may save to it, the desktop app's file is never touched here. */
    private class FixedPairing(private var p: Pairing) : PairingStore {
        override suspend fun load(): Pairing = p
        override suspend fun save(pairing: Pairing) { p = pairing }
        override suspend fun clear() = Unit
    }

    companion object {
        const val EXIT_SETUP = 2
        const val APP_ID = "net.prototux.nothingeven.hwcheck"
        const val APP_NAME = "NothingEven check"

        /** A port result in plain words. */
        internal fun describe(r: PortResult): String = when (r) {
            PortResult.Ok -> "acknowledged by the glasses"
            PortResult.NotConnected -> "the glasses are not connected"
            PortResult.Unsupported -> "these glasses or this firmware do not support it"
            PortResult.Cancelled -> "cancelled"
            is PortResult.Rejected -> "refused by the glasses" + (r.code?.let { " (code $it)" } ?: "") + ": ${r.detail}"
        }

        private fun bothReady(s: GlassesStatus) = Lens.entries.all { s.links[it] == LinkState.Ready }

        private fun anyError(s: GlassesStatus) = s.links.values.any { it == LinkState.Error }

        private fun states(s: GlassesStatus) = Lens.entries.joinToString(", ") { "${it.name} ${(s.links[it] ?: LinkState.Idle).name}" }

        private fun GlassesFacts.withStatus(s: GlassesStatus?): GlassesFacts = if (s == null) this else copy(
            firmware = s.firmware.mapKeys { it.key.name },
            battery = s.battery.mapKeys { it.key.name },
            charging = s.charging,
            wearing = s.wearing,
        )
    }
}
