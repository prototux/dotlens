package net.prototux.nothingeven.device.g2

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.link.FramePurpose
import net.prototux.nothingeven.core.link.HeartbeatKind
import net.prototux.nothingeven.core.link.LinkMetric
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.core.link.ProbeKind
import net.prototux.nothingeven.core.link.ReviveStep
import net.prototux.nothingeven.device.g2.events.InboundRouter
import net.prototux.nothingeven.device.g2.link.G2Heartbeats
import net.prototux.nothingeven.device.g2.link.G2Probes
import net.prototux.nothingeven.device.g2.link.StepRunner
import net.prototux.nothingeven.device.g2.ports.G2TextPort
import net.prototux.nothingeven.device.g2.protocol.DevCfgMessages
import net.prototux.nothingeven.device.g2.protocol.HubMessages
import net.prototux.nothingeven.device.g2.protocol.Inbound
import net.prototux.nothingeven.device.g2.protocol.ServiceTable
import net.prototux.nothingeven.device.g2.transport.G2Host
import net.prototux.nothingeven.device.g2.transport.G2Request
import net.prototux.nothingeven.device.g2.transport.ReplyKey

/** What the link host asks of the G2 driver: frames for heartbeats and probes, revive, state, inbound frames. */
internal class G2HostDelegate(
    private val status: MutableStateFlow<GlassesStatus>,
    private val router: InboundRouter,
    private val steps: StepRunner,
    private val text: G2TextPort,
    private val timeSyncProbe: () -> G2Request,
    private val logger: (String) -> Unit,
    private val metrics: (LinkMetric) -> Unit = {},
    private val audio: (ByteArray) -> Unit = {},
    /** The Hub-mode probe of a surface page (plugins), when the text port has no page up. */
    private val surfaceProbe: () -> G2Request? = { null },
) : G2Host.Delegate {
    override fun log(message: String) = logger(message)

    override fun onAudio(lens: Lens, bytes: ByteArray) = audio(bytes)

    override suspend fun onInbound(lens: Lens, inbound: Inbound) = router.route(lens, inbound)

    override fun onState(lens: Lens, from: LinkState, to: LinkState, reason: String?) {
        status.update { it.copy(links = it.links + (lens to to)) }
        log("[$lens] $from -> $to${reason?.let { ": $it" }.orEmpty()}")
    }

    // The sink feeds the metrics file; the log line still feeds the Console's counters (LogDiagnostics).
    override fun onMetric(metric: LinkMetric) {
        metrics(metric)
        log("metric $metric")
    }

    override suspend fun revive(lens: Lens, steps: List<ReviveStep>): ReviveStep? = this.steps.run(lens, steps)

    override fun heartbeat(lens: Lens, kind: HeartbeatKind): G2Request? = when (kind) {
        G2Heartbeats.HUB_KEEPALIVE -> keepalive(lens, FramePurpose.Heartbeat)
        G2Heartbeats.HUB_SESSION -> G2Request(ServiceTable.EVENHUB, lens, ReplyKey.None, purpose = FramePurpose.Heartbeat) {
            HubMessages.keepalive(it)
        }
        // The official app does not wait for an answer to the sync keepalive (§9). On fw 2.4.0.24 both lenses answer
        // it with its msgId; the host drops those replies as expected echoes, never as a liveness gate (I111).
        G2Heartbeats.SYNC -> G2Request(ServiceTable.DEV_CONFIG, lens, ReplyKey.None, purpose = FramePurpose.Heartbeat) {
            DevCfgMessages.heartbeat(it)
        }
        else -> null.also { log("unknown heartbeat ${kind.name}") }
    }

    override fun probe(lens: Lens, kind: ProbeKind): G2Request? {
        // Only the right lens answers service requests, so an acked probe on the left would always fail.
        if (lens != Lens.Right) return null
        return when (kind) {
            // No live text container (page just closed): the acked keepalive still exercises the Hub slot.
            G2Probes.HUB_TEXT -> text.probe() ?: surfaceProbe() ?: keepalive(lens, FramePurpose.Probe)
            G2Probes.TIME_SYNC -> timeSyncProbe()
            else -> null
        }
    }

    private fun keepalive(lens: Lens, purpose: FramePurpose) =
        G2Request(ServiceTable.EVENHUB, lens, ReplyKey.MsgId, purpose = purpose) { HubMessages.keepalive(it) }
}
