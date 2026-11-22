package net.prototux.nothingeven.platform.android.ble

import android.content.Context
import android.os.PowerManager
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * Keeps the CPU awake for a short while after the Bluetooth stack connected a client that no caller was waiting
 * for (decision D26): the caller's next connect (the engine's rate-limited reconnect, the ring's back-off) is a
 * timer that would otherwise wait for the phone to wake for another reason.
 */
internal interface StackWake {
    /** Holds the CPU for at most [STACK_WAKE]; a repeated call restarts that bound. */
    fun hold()

    fun release()

    companion object {
        val NONE = object : StackWake {
            override fun hold() = Unit
            override fun release() = Unit
        }

        /**
         * Ours, unverified on hardware: the longest wait before a caller connects again, the ring's 60 s maximum
         * back-off (`R1Driver.RECONNECT_MAX`); the glasses' engine reconnects within its 10 s recovery interval.
         * Once the link is set up the link service's own wake lock covers it, so the overlap costs nothing.
         */
        val STACK_WAKE: Duration = 1.minutes
    }
}

/** [StackWake] as a timed `PARTIAL_WAKE_LOCK`, one per link. Needs the WAKE_LOCK permission. */
internal class PartialStackWake(context: Context, tag: String) : StackWake {
    private val lock = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag)
        .apply { setReferenceCounted(false) }

    override fun hold() = lock.acquire(StackWake.STACK_WAKE.inWholeMilliseconds)

    override fun release() {
        if (lock.isHeld) lock.release()
    }
}
