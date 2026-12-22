package net.prototux.dotlens.device.g1

import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import net.prototux.dotlens.core.device.Lens
import net.prototux.dotlens.core.device.PortResult

/**
 * Who has the lens. The glasses drop a request to open one app over another in silence, and still answer it with
 * "ok", so the phone has to make room first, and refuse when one of its own apps is showing.
 */
internal class G1Screens(private val transport: G1Transport) {
    /** The app of ours on the lens. */
    @Volatile
    var current: G1Screen? = null
        private set

    /** Silent mode closes whatever opens within a second. */
    @Volatile
    var silent = false

    /** The screen id the right arm reports, 0 at rest; null without an answer. */
    suspend fun shown(): Int? = transport.ask(Lens.Right, G1Frames.whichScreen(transport.seq()))?.get(5)?.takeIf { it in 0 until UNKNOWN }

    suspend fun claim(app: G1Screen): PortResult {
        if (silent) return PortResult.Rejected(null, "the glasses are in silent mode")
        current?.let { if (it != app) return PortResult.Rejected(null, "the glasses are showing ${it.label}") }
        val id = shown()
        if (id != null && id > WAITING_FOR_HEAD_DOWN && !(id == app.id && current == app)) {
            exit().let { if (it != PortResult.Ok) return it }
            delay(CLOSING)
        }
        current = app
        return PortResult.Ok
    }

    /** The glasses opened [app] by themselves. */
    fun opened(app: G1Screen) {
        current = app
    }

    /** Ends [app] with the exit command, or with [how]. Nothing when it no longer shows. */
    suspend fun close(app: G1Screen, how: suspend () -> PortResult = ::exit): PortResult {
        if (current != app) return PortResult.Ok
        current = null
        return how()
    }

    /** The glasses closed it, or the link is gone. */
    fun lost() {
        current = null
    }

    suspend fun exit(): PortResult = transport.both(G1Frames.exit())

    private companion object {
        const val WAITING_FOR_HEAD_DOWN = 1
        const val UNKNOWN = 0xFF

        /** As the official app waits after closing the dashboard. */
        val CLOSING = 100.milliseconds
    }
}
