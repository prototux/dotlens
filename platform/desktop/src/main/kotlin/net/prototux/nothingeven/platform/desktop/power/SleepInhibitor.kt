package net.prototux.nothingeven.platform.desktop.power

import java.lang.System.Logger.Level

/** Result of [SleepInhibitor.acquire] and [SleepInhibitor.release]. */
sealed interface InhibitStatus {
    data object Held : InhibitStatus
    data object Released : InhibitStatus
    /** No lock was taken or released; the link keeps working, the machine may just suspend under it. */
    data class Unavailable(val detail: String) : InhibitStatus
}

/**
 * Keeps the machine from suspending while glasses are connected: the desktop half of g2cc fix 11 (Android
 * holds a PARTIAL_WAKE_LOCK). Idempotent: acquiring twice holds one lock, releasing without a lock is a no-op.
 */
class SleepInhibitor internal constructor(private val take: (why: String) -> AutoCloseable) : AutoCloseable {
    private var lock: AutoCloseable? = null

    @Synchronized
    fun acquire(why: String): InhibitStatus {
        if (lock != null) return InhibitStatus.Held
        return try {
            lock = take(why)
            InhibitStatus.Held
        } catch (e: InhibitException) {
            log.log(Level.WARNING, "sleep inhibitor unavailable: ${e.message}")
            InhibitStatus.Unavailable(e.message.orEmpty())
        }
    }

    @Synchronized
    fun release(): InhibitStatus {
        val held = lock ?: return InhibitStatus.Released
        lock = null
        return try {
            held.close()
            InhibitStatus.Released
        } catch (e: InhibitException) {
            log.log(Level.WARNING, "releasing the sleep inhibitor failed: ${e.message}")
            InhibitStatus.Unavailable(e.message.orEmpty())
        }
    }

    override fun close() {
        release()
    }

    companion object {
        private val log: System.Logger = System.getLogger("nothingeven.power")

        /**
         * A logind inhibitor. [what] defaults to `idle` (no automatic suspend while connected; an explicit
         * suspend or lid close still works) with mode `block`. See org.freedesktop.login1(5), Inhibit().
         */
        fun logind(who: String = "NothingEven", what: String = DEFAULT_WHAT, mode: String = DEFAULT_MODE): SleepInhibitor =
            SleepInhibitor { why -> LogindInhibit.take(what, who, why, mode) }

        const val DEFAULT_WHAT = "idle"
        const val DEFAULT_MODE = "block"
    }
}

internal class InhibitException(message: String, cause: Throwable? = null) : Exception(message, cause)
