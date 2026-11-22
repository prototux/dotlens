package net.prototux.nothingeven.platform.android.link

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import net.prototux.nothingeven.core.device.GlassesDriver
import net.prototux.nothingeven.core.device.RingDriver
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Runs the glasses driver, and the paired ring's driver next to it, for the foreground service: hands every kept
 * link's state to the [wakePolicy] (fix 11), reports a [LinkSummary] on every change, and restarts a driver after
 * an unexpected failure. Each driver's own loop sleeps until its `LinkEngine.nextDeadline()`.
 *
 * The ring lives as long as the glasses session: without glasses its input has nowhere to go.
 */
class LinkSupervisor(
    private val driver: GlassesDriver,
    private val wakeLock: CpuWakeLock,
    private val onSummary: (LinkSummary) -> Unit,
    private val log: (String) -> Unit = {},
    private val restartDelay: Duration = RESTART_DELAY,
    private val wakePolicy: WakePolicy = BoundedWakePolicy(log = log),
    private val sleep: suspend (Duration) -> Unit = { delay(it) },
    /** The paired ring's driver; its link is a second GattLink on the same central, owned by that driver. */
    private val ring: RingDriver? = null,
    /** What runs the link: the driver alone, or the driver with the features that feed it. */
    private val body: suspend () -> Unit = { driver.run() },
) {
    /**
     * Returns when the glasses driver has nothing to connect to (reported as [LinkPhase.NotPaired]); runs until
     * cancelled otherwise. The wake lock is released on every exit.
     */
    suspend fun run() {
        try {
            coroutineScope {
                val watcher = launch(start = CoroutineStart.UNDISPATCHED) { watch() }
                val ringRun = ring?.let { r -> launch { keepRunning("ring driver", report = false) { r.run() } } }
                keepRunning("glasses driver", report = true, body)
                ringRun?.cancel()
                watcher.cancel()
            }
            onSummary(LinkSummary(LinkPhase.NotPaired))
        } finally {
            wakeLock.release()
        }
    }

    /** Runs [block] until it returns; a failure is logged (and, for the glasses, shown) and retried after the delay. */
    private suspend fun keepRunning(what: String, report: Boolean, block: suspend () -> Unit) {
        while (true) {
            try {
                block()
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("$what failed, restarting in $restartDelay: $e")
                if (report) onSummary(LinkSummary(LinkPhase.Failed, e.message ?: e::class.simpleName))
                sleep(restartDelay)
            }
        }
    }

    /**
     * The current links first, synchronously: `combine` only emits after its collectors were dispatched, so a
     * driver failing at once would see its Failed summary overwritten by a late first Starting one.
     */
    private fun keptLinks(): Flow<KeptLinks> {
        val ringLink = ring?.status?.map { it.link } ?: flowOf(null)
        return combine(driver.status.map { it.links }, ringLink) { glasses, r -> KeptLinks(glasses, r) }
            .onStart { emit(KeptLinks(driver.status.value.links, ring?.status?.value?.link)) }
            .distinctUntilChanged()
    }

    private suspend fun watch(): Unit = coroutineScope {
        val links = keptLinks()
        launch(start = CoroutineStart.UNDISPATCHED) { wakePolicy.govern(links, wakeLock) }
        var last: LinkSummary? = null
        links.collect { k ->
            val summary = LinkSummary.of(k)
            if (summary != last) onSummary(summary)
            last = summary
        }
    }

    companion object {
        /** Ours: long enough not to spin on a persistent bug, short enough to be invisible after a glitch. */
        val RESTART_DELAY: Duration = 10.seconds
    }
}
