package net.prototux.nothingeven.platform.android.link

import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.link.LinkState
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** Every link the link service keeps: both lenses and, while one is paired and running, the ring. */
data class KeptLinks(val glasses: Map<Lens, LinkState> = emptyMap(), val ring: LinkState? = null) {
    val states: List<LinkState> get() = glasses.values + listOfNotNull(ring)
}

/**
 * How the link service keeps the CPU awake for the links' timers and reconnects while the phone may sleep
 * (g2cc fix 11). This is the one place the architect's decision on I32 is applied: [BoundedWakePolicy] today; a
 * long-lived autoConnect or an alarm-driven retry would be another implementation handed to [LinkSupervisor].
 * (A long-lived autoConnect also needs the GATT adapter to keep its client open while down, which today it
 * closes on loss; that part cannot live here.)
 */
fun interface WakePolicy {
    /** Drives [wakeLock] from the kept links' states until cancelled. The supervisor releases it afterwards. */
    suspend fun govern(links: Flow<KeptLinks>, wakeLock: CpuWakeLock)
}

/** How long the CPU must stay awake for the link's timers (g2cc fix 11; decision I32). */
enum class WakeNeed {
    /** Idle or Error everywhere: nothing is scheduled. */
    None,

    /** A link is up (heartbeats, watchdog) or in a setup step (Negotiating, Reviving): until that ends. */
    Held,

    /**
     * Every active link is Connecting or Recovering: only for a bounded time. The engine retries forever, so
     * glasses that are off or out of range would otherwise keep the CPU awake all night.
     */
    Bounded,
}

/**
 * Under Doze, coroutine delays of a bare foreground service stretched a 10 s cadence to 13-28 s (g2cc fix 11),
 * so the lock is held while those timers matter. Outside [WakeNeed.Held] retries run when the phone wakes.
 * The ring counts like a lens: its link has the same engine timers (a choice for the architect, see I32).
 */
fun wakeNeed(states: Collection<LinkState>): WakeNeed = when {
    states.any { it in UP || it == LinkState.Negotiating || it == LinkState.Reviving } -> WakeNeed.Held
    states.any { it == LinkState.Connecting || it == LinkState.Recovering } -> WakeNeed.Bounded
    else -> WakeNeed.None
}

/**
 * Decision I32 as written: the lock is held while a link is up or in setup; when every kept link is down it is
 * held for [reconnectAwake] per down stretch, then released until a link comes up or the links stop.
 */
class BoundedWakePolicy(
    private val reconnectAwake: Duration = RECONNECT_AWAKE,
    private val sleep: suspend (Duration) -> Unit = { delay(it) },
    private val log: (String) -> Unit = {},
) : WakePolicy {
    override suspend fun govern(links: Flow<KeptLinks>, wakeLock: CpuWakeLock): Unit = coroutineScope {
        // The budget of the current all-down stretch; it stays spent until a link comes up or the links stop.
        var budget: Job? = null
        links.map { wakeNeed(it.states) }.distinctUntilChanged().collect { need ->
            if (need != WakeNeed.Bounded) {
                budget?.cancel()
                budget = null
            }
            when (need) {
                WakeNeed.Held -> wakeLock.acquire()
                WakeNeed.None -> wakeLock.release()
                WakeNeed.Bounded -> if (budget == null) {
                    wakeLock.acquire()
                    budget = launch {
                        sleep(reconnectAwake)
                        log("no link up for $reconnectAwake: wake lock released until one is")
                        wakeLock.release()
                    }
                }
            }
        }
    }

    companion object {
        /**
         * Ours, unverified on hardware: about four reconnect cycles (10 s rate limit + 20 s attempt), enough for
         * a short dropout. After it, retries run when the phone wakes for another reason (decision I32).
         */
        val RECONNECT_AWAKE: Duration = 2.minutes
    }
}

internal val UP = setOf(LinkState.Ready, LinkState.Probing)
