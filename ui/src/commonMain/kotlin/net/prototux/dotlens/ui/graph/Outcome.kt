package net.prototux.nothingeven.ui.graph

import net.prototux.nothingeven.core.device.PortResult

/** Result of an app action (pairing, config, endpoint test) as the screens show it. Never thrown. */
sealed interface Outcome {
    data class Ok(val detail: String? = null) : Outcome

    /** Not available on this platform or not built yet; [detail] says why. */
    data class Unsupported(val detail: String) : Outcome

    data class Failed(val detail: String) : Outcome
}

fun PortResult.toOutcome(): Outcome = when (this) {
    PortResult.Ok -> Outcome.Ok()
    PortResult.NotConnected -> Outcome.Failed("Glasses not connected")
    PortResult.Unsupported -> Outcome.Unsupported("Not supported by these glasses or this firmware yet")
    PortResult.Cancelled -> Outcome.Failed("Cancelled")
    is PortResult.Rejected -> Outcome.Failed("Rejected by the glasses: $detail" + (code?.let { " (code $it)" } ?: ""))
}
