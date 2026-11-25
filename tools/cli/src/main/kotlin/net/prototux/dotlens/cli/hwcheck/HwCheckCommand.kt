package net.prototux.nothingeven.cli.hwcheck

import java.nio.file.Paths
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import net.prototux.nothingeven.cli.Ask
import net.prototux.nothingeven.core.data.FilePairingStore
import net.prototux.nothingeven.platform.desktop.ble.BluezCentral

/**
 * `ne hwcheck [options]`: runs [HwCheck] on BlueZ (the system bus), with the desktop app's saved pairing
 * (`$XDG_DATA_HOME/nothingeven/pairing.json`) as the default glasses. Returns the exit code.
 */
fun hwcheck(args: List<String>): Int {
    val options = HwCheckOptions.parse(args) ?: run {
        System.err.println(HwCheckOptions.USAGE)
        return 2
    }
    val report = options.out ?: Paths.get("hwcheck-${STAMP.format(java.time.Instant.now())}.json")
    val saved = FilePairingStore(Ask.dataDir().resolve("pairing.json")) { System.err.println(it) }
    var central: BluezCentral? = null
    return try {
        runBlocking {
            disconnectOnCtrlC(coroutineContext.job) {
                HwCheck(options, ConsolePrompter(), { BluezCentral.system(options.adapter).also { central = it } }, saved, report).check()
            }
        }
    } finally {
        // Closes the bus connection; the driver has already disconnected both lenses.
        central?.close()
    }
}

/**
 * Ctrl-C ends the JVM without unwinding coroutines, and BlueZ may keep both lenses connected (and away from the
 * phone) after the process is gone (unverified). The shutdown hook cancels the check instead, so the driver disconnects, and
 * waits up to [SHUTDOWN_GRACE_MS] for it. The report written after the last finished step stays as it is.
 */
private suspend fun <T> disconnectOnCtrlC(job: Job, block: suspend () -> T): T {
    val main = Thread.currentThread()
    val hook = Thread {
        job.cancel()
        main.join(SHUTDOWN_GRACE_MS)
    }
    Runtime.getRuntime().addShutdownHook(hook)
    try {
        return block()
    } finally {
        // Throws while the JVM is already shutting down; the hook is running then anyway.
        runCatching { Runtime.getRuntime().removeShutdownHook(hook) }
    }
}

private const val SHUTDOWN_GRACE_MS = 3_000L

private val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)
