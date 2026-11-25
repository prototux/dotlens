package net.prototux.nothingeven.core.link

/** The one state per link (g2cc fix 16: no side flags that can get stuck). */
enum class LinkState {
    /** Not started, or stopped. */
    Idle,
    Connecting,
    /** Connected; MTU, priority and PHY being set up. */
    Negotiating,
    /** Running the init or revive step list from the driver. */
    Reviving,
    Ready,
    /** Watchdog saw too many bad ticks; a probe is outstanding. Writes still flow. */
    Probing,
    /** Link lost, probe or init failed, adapter off; waiting for the rate limit, then reconnecting to the cached address. */
    Recovering,
    /**
     * Unrecoverable without user action: MTU below the policy minimum after retries, missing characteristics,
     * or an init that failed every retry. A new Start leaves it.
     */
    Error,
}
