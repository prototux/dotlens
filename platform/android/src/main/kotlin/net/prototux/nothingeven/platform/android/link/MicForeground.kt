package net.prototux.nothingeven.platform.android.link

/**
 * The link service's foreground type `microphone`, which Android 14+ requires to capture the phone mic while the
 * app is in the background (Even AI on the phone mic). The capture calls [begin] before it records and [end]
 * after; the running link service [attach]es the call that changes its foreground types. Counted, so overlapping
 * captures share one switch. Thread-safe.
 *
 * Unverified on hardware: whether a service restarted by the system (START_STICKY, a background start) may add
 * the type; Android documents while-in-use types as refused for background starts, so [begin] then fails.
 */
class MicForeground {
    private val lock = Any()
    private var users = 0
    private var apply: ((Boolean) -> Boolean)? = null

    /** False when no link service runs or Android refused the type: the caller must not record then. */
    fun begin(): Boolean = synchronized(lock) {
        val set = apply ?: return false
        if (users == 0 && !set(true)) return false
        users++
        true
    }

    /** Ends one [begin] that returned true; the type goes once the last capture ended. */
    fun end(): Unit = synchronized(lock) {
        if (users == 0) return
        users--
        if (users == 0) apply?.invoke(false)
    }

    /**
     * [apply] sets the service's foreground types with (true) or without (false) the microphone and returns
     * whether Android accepted them. A capture that began before is re-applied.
     */
    fun attach(apply: (Boolean) -> Boolean): Unit = synchronized(lock) {
        this.apply = apply
        if (users > 0 && !apply(true)) users = 0
    }

    /** The service stopped: captures in flight lose the type with it. */
    fun detach(): Unit = synchronized(lock) {
        apply = null
        users = 0
    }
}
