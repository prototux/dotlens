package net.prototux.nothingeven.platform.android.link

/**
 * One while-in-use foreground type of the link service, switched on only while something uses it: `microphone`
 * (Android 14+ needs it to capture the phone mic in the background, Even AI on the phone mic) and `location`
 * (Android 10+ needs it for GPS fixes in the background, a Navigate trip on the phone's GPS). The user calls
 * [begin] before it starts and [end] after; the running link service [attach]es the call that changes its
 * foreground types. Counted, so overlapping users share one switch. Thread-safe.
 *
 * Unverified on hardware: whether a service restarted by the system (START_STICKY, a background start) may add
 * the type; Android documents while-in-use types as refused for background starts, so [begin] then fails.
 */
class ForegroundType {
    private val lock = Any()
    private var users = 0
    private var apply: ((Boolean) -> Boolean)? = null

    /** False when no link service runs or Android refused the type (a capture must not record then). */
    fun begin(): Boolean = synchronized(lock) {
        val set = apply ?: return false
        if (users == 0 && !set(true)) return false
        users++
        true
    }

    /** Ends one [begin] that returned true; the type goes once the last user ended. */
    fun end(): Unit = synchronized(lock) {
        if (users == 0) return
        users--
        if (users == 0) apply?.invoke(false)
    }

    /**
     * [apply] sets the service's foreground types with (true) or without (false) this type and returns
     * whether Android accepted them. A user that began before is re-applied.
     */
    fun attach(apply: (Boolean) -> Boolean): Unit = synchronized(lock) {
        this.apply = apply
        if (users > 0 && !apply(true)) users = 0
    }

    /** The service stopped: users in flight lose the type with it. */
    fun detach(): Unit = synchronized(lock) {
        apply = null
        users = 0
    }
}
