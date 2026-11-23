package net.prototux.nothingeven.core.link

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * How an adapter connects. Defaults are g2cc fix 4 (autoConnect + 10 x 500 ms, so a body-block of up to
 * ~5 s does not end the attempt); unverified on hardware with this app.
 */
data class ConnectOpts(
    /**
     * Android: an attempt that times out stays pending with the Bluetooth stack, so the stack reconnects while
     * the CPU sleeps and the next [GattLink.connect] adopts it (decision D26). BlueZ has no equivalent.
     */
    val autoConnect: Boolean = true,
    val attempts: Int = DEFAULT_CONNECT_ATTEMPTS,
    val retryDelay: Duration = DEFAULT_CONNECT_RETRY_DELAY,
    /** Per attempt; v1 `GattDevice.connect` used 20 s. */
    val attemptTimeout: Duration = 20.seconds,
    /** Characteristics whose notifications (CCCD 0x0100) the adapter enables before returning. */
    val notify: Set<CharId> = emptySet(),
    /**
     * The device may use a random static address (the R1; the official capture's ring address has its top two bits
     * set, a Nordic default). Android 13+ then dials an address whose first octet has bits 0xC0 set as random when
     * neither a scan nor a bond told the stack its type. Not set for the glasses: their type is unknown and a public
     * address can have those bits too.
     */
    val mayBeRandomStatic: Boolean = false,
) {
    init {
        require(attempts >= 1) { "attempts must be >= 1, was $attempts" }
    }

    companion object {
        const val DEFAULT_CONNECT_ATTEMPTS = 10
        val DEFAULT_CONNECT_RETRY_DELAY = 500.milliseconds
    }
}

sealed interface ConnectResult {
    /** Services discovered and every [ConnectOpts.notify] characteristic subscribed. */
    data class Connected(val mtu: Int) : ConnectResult
    data class MissingCharacteristics(val missing: Set<CharId>) : ConnectResult
    data class Failed(val attempts: Int, val code: Int?, val detail: String) : ConnectResult
    /** Bluetooth off, no adapter, or permission denied. */
    data class AdapterUnavailable(val detail: String) : ConnectResult
}
