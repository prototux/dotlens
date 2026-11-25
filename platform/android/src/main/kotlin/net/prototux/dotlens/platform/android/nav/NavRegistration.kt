package net.prototux.nothingeven.platform.android.nav

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration

/**
 * The registration for navigation updates of one guidance collection, on binder [B] (OsmAnd's AIDL interface;
 * no Android types, so it is tested on the JVM). [register] is a blocking binder call returning the callback id,
 * or [NOT_REGISTERED] to retry after [retry]; it runs in [scope] (Dispatchers.IO in the app).
 *
 * The teardown order matters: a registration still inside its binder call when the collection ends would land
 * after an unregister made at once, and OsmAnd would keep calling a dead callback. [finish] therefore joins the
 * registration job first and only then unregisters whatever it registered.
 */
internal class NavRegistration<B : Any>(
    private val scope: CoroutineScope,
    private val retry: Duration,
    private val register: (B) -> Long,
) {
    private val job = AtomicReference<Job?>(null)

    /** The binder the callback is registered with, and its id; null while not registered. */
    private val registered = AtomicReference<Pair<B, Long>?>(null)

    /** Registers with [bound] (a new connection), retrying until it is accepted; replaces an earlier attempt. */
    fun start(bound: B) {
        val next = scope.launch {
            // Identity: an id from an earlier binder (OsmAnd restarted) does not count for this one.
            while (registered.get()?.first !== bound) {
                val id = register(bound)
                if (id != NOT_REGISTERED) registered.set(bound to id) else delay(retry)
            }
        }
        job.getAndSet(next)?.cancel()
    }

    /** The service went away: its registration died with it. */
    fun lost() {
        job.getAndSet(null)?.cancel()
        registered.set(null)
    }

    /** Waits for a registration in flight, then hands what was registered (if anything) to [unregister]. */
    suspend fun finish(unregister: (B, Long) -> Unit) {
        job.getAndSet(null)?.cancelAndJoin()
        registered.getAndSet(null)?.let { (bound, id) -> unregister(bound, id) }
    }

    companion object {
        const val NOT_REGISTERED = -1L
    }
}
