package net.prototux.nothingeven.core.features.navigate

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.navigate.Guidance
import net.prototux.nothingeven.core.device.navigate.NavigationPort
import net.prototux.nothingeven.core.features.navigate.map.MapPainter
import kotlin.time.Clock

/** What the phone UI shows of Navigate. */
sealed interface NavigateStatus {
    data object Idle : NavigateStatus
    data class Planning(val destination: String) : NavigateStatus
    data class Guiding(val destination: String, val guidance: Guidance?) : NavigateStatus
    data class Arrived(val destination: String) : NavigateStatus

    /** [reason] is what the glasses show, [detail] why (for the log and the phone). */
    data class Failed(val destination: String, val reason: String, val detail: String = "") : NavigateStatus
}

/**
 * One trip on the glasses' navigation screen: guidance lines when they change, "recalculating", arrival, errors.
 * Maps are drawn on their own coroutine from the latest position only, so a slow map push never holds up a turn.
 */
internal class TripScreen(
    private val port: NavigationPort,
    private val label: String,
    private val format: GuidanceFormat,
    private val clock: Clock,
    private val workMethod: Int,
    painter: MapPainter?,
    scope: CoroutineScope,
    private val status: MutableStateFlow<NavigateStatus>,
    private val log: (String) -> Unit,
) {
    enum class End { Arrived, Ended, Failed }

    private var last: Guidance? = null
    private val maps = Channel<MapView>(Channel.CONFLATED)
    private val mapJob: Job? = painter?.let { p -> scope.launch { for (v in maps) p.update(v) } }

    init {
        status.value = NavigateStatus.Guiding(label, null)
    }

    /** Puts [u] on the glasses; non-null when the trip is over. */
    suspend fun show(u: NavUpdate): End? = when (u) {
        is NavUpdate.Step -> {
            step(u)
            null
        }
        NavUpdate.Rerouting -> {
            report("recalculating", port.recalculating())
            null
        }
        NavUpdate.Arrived -> {
            report("arrival", port.arrived())
            status.value = NavigateStatus.Arrived(label)
            End.Arrived
        }
        NavUpdate.Ended -> End.Ended
        is NavUpdate.Failed -> {
            report("error line", port.error(u.reason))
            status.value = NavigateStatus.Failed(label, u.reason)
            End.Failed
        }
    }

    fun close() {
        mapJob?.cancel()
        maps.close()
    }

    private suspend fun step(s: NavUpdate.Step) {
        val g = format.guidance(s, clock.now(), workMethod)
        if (g != last) {
            last = g
            report("guidance", port.guidance(g))
            status.value = NavigateStatus.Guiding(label, g)
        }
        s.map?.let { maps.trySend(it) }
    }

    private fun report(what: String, r: PortResult) {
        if (r != PortResult.Ok) log("navigate: $what $r")
    }
}
