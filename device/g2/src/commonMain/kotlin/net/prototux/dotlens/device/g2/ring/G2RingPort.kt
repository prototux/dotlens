package net.prototux.nothingeven.device.g2.ring

import kotlin.time.Duration
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.link.FramePurpose
import net.prototux.nothingeven.device.g2.link.StepAction
import net.prototux.nothingeven.device.g2.link.StepOutcome
import net.prototux.nothingeven.device.g2.protocol.DevCfgMessages
import net.prototux.nothingeven.device.g2.protocol.ServiceTable
import net.prototux.nothingeven.device.g2.transport.G2Reply
import net.prototux.nothingeven.device.g2.transport.G2Request
import net.prototux.nothingeven.device.g2.transport.G2Transport
import net.prototux.nothingeven.device.g2.transport.toPortResult

/**
 * [RingRegistrationPort] for the G2: RING_CONNECT_INFO (SID `0x80` DEV_CONFIG, command 6, the ring MAC
 * little-endian per I20) on the right lens, as v1 `session.register_ring` sent it. Unverified on hardware:
 * whether current firmware needs this or the official prelude's SID `0x91` registration (`G2_BLE_PROTOCOL.md`
 * §4 step 11), the byte order, and whether the glasses answer it at all (v1 waited for an ack).
 *
 * [reviveRegistration] replaces the init sequence's ring step, so a ring registered at run time is the one the
 * glasses hear about again after every reconnect (PLAN §2.2 fix 15: ring registration re-send).
 */
class G2RingPort(
    private val transport: G2Transport,
    private val timeout: Duration,
    /** The paired ring from the pairing store, used until [register] names one. */
    private val paired: () -> BdAddr?,
) : RingRegistrationPort {
    @kotlin.concurrent.Volatile
    private var registered: BdAddr? = null

    /** The ring the glasses are told about on init and revive. */
    val ring: BdAddr? get() = registered ?: paired()

    override suspend fun register(ring: BdAddr): PortResult {
        registered = ring
        return send(ring, FramePurpose.Content).toPortResult()
    }

    /** Init and revive step: the ring again, on the right lens; no reply is best effort, as in the init step. */
    val reviveRegistration: StepAction = revive@{ lens ->
        if (lens != Lens.Right) return@revive StepOutcome.Skipped("the ring is registered on the right lens")
        val addr = ring ?: return@revive StepOutcome.Skipped("no ring paired")
        when (val r = send(addr, FramePurpose.Init)) {
            G2Reply.TimedOut -> StepOutcome.Skipped("no reply within $timeout (best effort)")
            else -> when (val result = r.toPortResult()) {
                PortResult.Ok -> StepOutcome.Passed
                else -> StepOutcome.Failed(result.toString())
            }
        }
    }

    private suspend fun send(ring: BdAddr, purpose: FramePurpose): G2Reply =
        transport.send(
            G2Request(ServiceTable.DEV_CONFIG, Lens.Right, timeout = timeout, purpose = purpose) {
                DevCfgMessages.ringConnectInfo(it, ring)
            },
        )
}
