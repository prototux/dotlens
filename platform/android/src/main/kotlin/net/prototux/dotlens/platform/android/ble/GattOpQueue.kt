package net.prototux.nothingeven.platform.android.ble

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.nothingeven.core.link.CharId
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration

/** Which callback finishes an operation. */
internal sealed interface OpKey {
    data object Discover : OpKey
    data object Mtu : OpKey
    data class Descriptor(val ch: CharId) : OpKey
    data class Write(val ch: CharId) : OpKey
    data class Read(val ch: CharId) : OpKey
}

internal sealed interface OpOutcome {
    /** The callback arrived with this GATT status. */
    data class Done(val status: Int) : OpOutcome

    /** The start call refused the operation; no callback will come. */
    data class NotStarted(val code: Int) : OpOutcome

    data object TimedOut : OpOutcome

    /** The link went away before or while the operation ran. */
    data object Aborted : OpOutcome
}

/**
 * Android allows one outstanding GATT operation per client: a second one started before the first one's
 * callback is refused. This queue runs operations strictly one at a time, in submission order (the mutex is
 * fair), and each waits for its own callback ([complete] with the matching [OpKey]).
 *
 * A timed-out operation's callback may still arrive late; it is ignored unless an operation with the same
 * key is pending by then. Android keeps itself busy until that callback, so such an overlap needs the late
 * callback to land in the instant between two operations; accepted.
 */
internal class GattOpQueue {
    private class Pending(val key: OpKey) {
        val done = CompletableDeferred<OpOutcome>()
    }

    private val mutex = Mutex()
    private val pending = AtomicReference<Pending?>(null)

    /** Bumped by [abortAll]; operations queued before it end as [OpOutcome.Aborted] without starting. */
    private val epoch = AtomicInteger(0)

    suspend fun run(key: OpKey, timeout: Duration, start: () -> Int): OpOutcome {
        val submitted = epoch.get()
        return mutex.withLock {
            if (epoch.get() != submitted) return@withLock OpOutcome.Aborted
            val p = Pending(key)
            // Set before starting: the callback can arrive on a Binder thread before start() returns.
            pending.set(p)
            try {
                val code = start()
                if (code != GattCodes.STARTED) return@withLock OpOutcome.NotStarted(code)
                withTimeoutOrNull(timeout) { p.done.await() } ?: OpOutcome.TimedOut
            } finally {
                pending.compareAndSet(p, null)
            }
        }
    }

    /** Finishes the pending operation if it waits for [key]; returns whether one did. */
    fun complete(key: OpKey, status: Int): Boolean {
        val p = pending.get() ?: return false
        return p.key == key && p.done.complete(OpOutcome.Done(status))
    }

    /** Ends the running operation and every queued one with [OpOutcome.Aborted] (link lost or closed). */
    fun abortAll() {
        epoch.incrementAndGet()
        pending.get()?.done?.complete(OpOutcome.Aborted)
    }
}
