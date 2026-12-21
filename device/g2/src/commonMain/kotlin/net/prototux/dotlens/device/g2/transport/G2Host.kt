package net.prototux.dotlens.device.g2.transport

import kotlin.time.Clock
import kotlin.time.Duration
import kotlinx.coroutines.delay
import net.prototux.dotlens.core.device.FrameTrace
import net.prototux.dotlens.core.device.Lens
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.link.BdAddr
import net.prototux.dotlens.core.link.BleCentral
import net.prototux.dotlens.core.link.HeartbeatKind
import net.prototux.dotlens.core.link.LinkEngine
import net.prototux.dotlens.core.link.LinkId
import net.prototux.dotlens.core.link.LinkMetric
import net.prototux.dotlens.core.link.LinkMode
import net.prototux.dotlens.core.link.LinkState
import net.prototux.dotlens.core.link.ProbeKind
import net.prototux.dotlens.core.link.ReviveStep
import net.prototux.dotlens.core.link.WriteStatus
import net.prototux.dotlens.core.link.host.LinkHost
import net.prototux.dotlens.core.link.host.LinkReply
import net.prototux.dotlens.device.g2.link.G2Links
import net.prototux.dotlens.device.g2.protocol.Inbound

/** The two G2 lenses on a [LinkHost] with the [G2Codec], in the driver's terms ([Lens], [G2Reply]). */
internal class G2Host(
    central: BleCentral,
    clock: Clock,
    engine: LinkEngine,
    private val delegate: Delegate,
    sleep: suspend (Duration) -> Unit = { delay(it) },
    trace: FrameTrace? = null,
) : G2Transport {
    interface Delegate {
        /** Every decoded frame, in arrival order, after reply matching. */
        suspend fun onInbound(lens: Lens, inbound: Inbound)
        fun onState(lens: Lens, from: LinkState, to: LinkState, reason: String?)
        fun onMetric(metric: LinkMetric)
        suspend fun revive(lens: Lens, steps: List<ReviveStep>): ReviveStep?
        fun heartbeat(lens: Lens, kind: HeartbeatKind): G2Request?
        fun probe(lens: Lens, kind: ProbeKind): G2Request?
        fun log(message: String)

        /** One microphone notification (`G2Gatt.AUDIO_NOTIFY`, raw LC3, not AA-framed); must return at once. */
        fun onAudio(lens: Lens, bytes: ByteArray) {}
    }

    private val host = LinkHost(
        central, clock, engine, G2Codec(clock, trace, delegate::onAudio, delegate::log), ByLens(delegate), sleep,
    )

    override suspend fun send(request: G2Request): G2Reply = when (val r = host.send(request)) {
        LinkReply.Written -> G2Reply.Written
        is LinkReply.Replied -> G2Reply.Replied(r.inbound)
        LinkReply.TimedOut -> G2Reply.TimedOut
        LinkReply.Cancelled -> G2Reply.Failed(PortResult.Cancelled)
        is LinkReply.Refused -> G2Reply.Failed(PortResult.Rejected(null, r.reason))
        is LinkReply.Failed -> G2Reply.Failed(r.status.toPortResult())
    }

    fun setMode(mode: LinkMode) = host.setMode(mode)

    /** Connects to [targets] and serves the links until cancelled. */
    suspend fun run(targets: Map<Lens, BdAddr>) = host.run(targets.mapKeys { G2Links.id(it.key) })

    private class ByLens(private val d: Delegate) : LinkHost.Delegate<G2Request, Inbound> {
        override suspend fun onInbound(link: LinkId, inbound: Inbound) = d.onInbound(lens(link), inbound)
        override fun onState(link: LinkId, from: LinkState, to: LinkState, reason: String?) =
            d.onState(lens(link), from, to, reason)

        override fun onMetric(metric: LinkMetric) = d.onMetric(metric)
        override suspend fun revive(link: LinkId, steps: List<ReviveStep>) = d.revive(lens(link), steps)
        override fun heartbeat(link: LinkId, kind: HeartbeatKind) = d.heartbeat(lens(link), kind)
        override fun probe(link: LinkId, kind: ProbeKind) = d.probe(lens(link), kind)
        override fun log(message: String) = d.log(message)

        private fun lens(link: LinkId): Lens = checkNotNull(G2Links.lens(link)) { "not a G2 link: $link" }
    }
}

internal fun WriteStatus.toPortResult(): PortResult = when (this) {
    WriteStatus.Ok -> PortResult.Ok
    WriteStatus.NotConnected -> PortResult.NotConnected
    is WriteStatus.UnknownCharacteristic -> PortResult.Rejected(null, "characteristic ${ch.characteristic} not found")
    is WriteStatus.TooLong -> PortResult.Rejected(null, "write of $size B exceeds $max B")
    is WriteStatus.Failed -> PortResult.Rejected(code, detail)
}
