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
import kotlin.time.Duration.Companion.seconds

/** Every link the link service keeps: both lenses and, while one is paired and running, the ring. */
data class KeptLinks(val glasses: Map<Lens, LinkState> = emptyMap(), val ring: LinkState? = null) {
    val states: List<LinkState> get() = glasses.values + listOfNotNull(ring)
}

/**
 * How the link service keeps the CPU awake for the links' timers while the phone may sleep (g2cc fix 11).
 * [LinkedWakePolicy] applies decision D26; the supervisor takes another implementation for tests or experiments.
 */
fun interface WakePolicy {
    /** Drives [wakeLock] from the kept links' states until cancelled. The supervisor releases it afterwards. */
    suspend fun govern(links: Flow<KeptLinks>, wakeLock: CpuWakeLock)
}

/** What the kept links need from the CPU (decision D26). */
enum class WakeNeed {
    /** Idle or Error everywhere: nothing is scheduled. */
    None,

    /** A link is up (heartbeats, watchdog) or in a setup step (Negotiating, Reviving): until that ends. */
    Held,

    /**
     * Every active link is Connecting or Recovering: the Android adapter has handed a pending autoConnect
     * connection to the Bluetooth stack, which reconnects while the CPU sleeps, so no lock.
     */
    Waiting,
}

/**
 * Under Doze, coroutine delays of a bare foreground service stretched a 10 s cadence to 13-28 s (g2cc fix 11),
 * so the lock is held while those timers matter. The ring counts like a lens: its link has the same timers.
 */
fun wakeNeed(states: Collection<LinkState>): WakeNeed = when {
    states.any { it in LINKED } -> WakeNeed.Held
    states.any { it == LinkState.Connecting || it == LinkState.Recovering } -> WakeNeed.Waiting
    else -> WakeNeed.None
}

/**
 * Decision D26: the lock is held only while a link is linked ([WakeNeed.Held]); while every link waits for the
 * Bluetooth stack ([WakeNeed.Waiting]) it is not. Replaces I32's 2-minute reconnect budget.
 *
 * One exception, ours: when the last linked link goes down, the lock stays for [handoff] so the engine's
 * rate-limited reconnect (10 s) or the ring's first back-off (5 s) can hand the pending connection to the stack
 * before the CPU sleeps. Otherwise a recovery that disconnects first (failed probe or revive) would wait for the
 * phone's next wake-up with no connection pending. The handoff is granted once per loss, never while links only
 * cycle between Connecting and Recovering.
 */
class LinkedWakePolicy(
    private val handoff: Duration = RECONNECT_HANDOFF,
    private val sleep: suspend (Duration) -> Unit = { delay(it) },
    private val log: (String) -> Unit = {},
) : WakePolicy {
    override suspend fun govern(links: Flow<KeptLinks>, wakeLock: CpuWakeLock): Unit = coroutineScope {
        var handing: Job? = null
        var last = WakeNeed.None
        links.map { wakeNeed(it.states) }.distinctUntilChanged().collect { need ->
            handing?.cancel()
            handing = null
            when (need) {
                WakeNeed.Held -> wakeLock.acquire()
                WakeNeed.None -> wakeLock.release()
                WakeNeed.Waiting -> if (last == WakeNeed.Held) {
                    handing = launch {
                        sleep(handoff)
                        log("no link up: wake lock released; the Bluetooth stack holds the pending connections")
                        wakeLock.release()
                    }
                } else {
                    wakeLock.release()
                }
            }
            last = need
        }
    }

    companion object {
        /**
         * Ours, unverified on hardware: the engine's 10 s recovery interval (fix 13) plus the dial, and above the
         * ring's 5 s first back-off.
         */
        val RECONNECT_HANDOFF: Duration = 15.seconds
    }
}

/** Connected, or in a setup step: the states whose engine timers need the CPU. */
internal val LINKED = setOf(LinkState.Negotiating, LinkState.Reviving, LinkState.Ready, LinkState.Probing)

internal val UP = setOf(LinkState.Ready, LinkState.Probing)
