package net.prototux.nothingeven.platform.android.link

import android.annotation.SuppressLint
import android.content.Context
import android.os.PowerManager

/** A non-reference-counted CPU wake lock: [acquire] and [release] are idempotent. */
interface CpuWakeLock {
    val held: Boolean
    fun acquire()
    fun release()
}

/** `PARTIAL_WAKE_LOCK`: the CPU runs, the screen may sleep. Needs the WAKE_LOCK permission. */
class PartialWakeLock(context: Context, tag: String = "NothingEven:link") : CpuWakeLock {
    private val lock = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag)
        .apply { setReferenceCounted(false) }

    override val held: Boolean get() = lock.isHeld

    // No platform timeout: the WakePolicy releases it (BoundedWakePolicy: no link up for RECONNECT_AWAKE, or every
    // link Idle or Error; fix 11, decision I32), and the supervisor on every exit.
    @SuppressLint("WakelockTimeout")
    override fun acquire() = lock.acquire()

    override fun release() {
        if (lock.isHeld) lock.release()
    }
}
