package net.prototux.dotlens.core.link

/** Everything the engine reacts to. The host feeds adapter results and driver decisions back as inputs. */
sealed interface LinkInput {
    /** Connect to cached addresses (from the pairing store; no scan, fix 14). */
    data class Start(val targets: Map<LinkId, BdAddr>) : LinkInput

    data object Stop : LinkInput

    /** Time passed; the host sends this at [LinkEngine.nextDeadline] at the latest. */
    data object Tick : LinkInput

    data class Gatt(val link: LinkId, val event: GattEvent) : LinkInput

    data class ConnectDone(val link: LinkId, val result: ConnectResult) : LinkInput

    /** [mtu] null: the link went down during the exchange. */
    data class MtuDone(val link: LinkId, val mtu: Int?) : LinkInput

    data class WriteDone(val link: LinkId, val token: FrameToken, val packet: Int, val status: WriteStatus) : LinkInput

    /** Queue a frame (heartbeat and probe frames too: the driver builds them on request). */
    data class Send(val frame: OutFrame) : LinkInput

    /** The driver decoded an ack echoing [key] (the G2 msgId). Unmatched keys are counted, not errors. */
    data class Ack(val link: LinkId, val key: Int) : LinkInput

    /** Drop every queued or in-flight frame of [group]; each gets [FrameOutcome.Cancelled]. */
    data class Cancel(val group: String) : LinkInput

    data class ModeChanged(val mode: LinkMode) : LinkInput

    /**
     * The driver has no probe frame for [link] in the current mode (e.g. that link answers nothing). The engine
     * stays Ready and starts counting bad ticks again: it never fails a probe it never sent.
     */
    data class ProbeUnavailable(val link: LinkId) : LinkInput

    /** The driver ran a [LinkOutput.Revive] list; [failed] is the first step that failed, null if all passed. */
    data class ReviveDone(val link: LinkId, val failed: ReviveStep?) : LinkInput
}
