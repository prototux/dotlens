package net.prototux.nothingeven.device.g2.link

import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.link.FramePurpose
import net.prototux.nothingeven.core.link.ReviveStep
import net.prototux.nothingeven.device.g2.protocol.DevCfgMessages
import net.prototux.nothingeven.device.g2.protocol.ReplyCheck
import net.prototux.nothingeven.device.g2.protocol.ServiceTable
import net.prototux.nothingeven.device.g2.protocol.SettingMessages
import net.prototux.nothingeven.device.g2.protocol.SystemMessages
import net.prototux.nothingeven.device.g2.transport.G2Reply
import net.prototux.nothingeven.device.g2.transport.G2Request
import net.prototux.nothingeven.device.g2.transport.G2Transport
import net.prototux.nothingeven.device.g2.transport.ReplyKey

/**
 * The status-checked prelude (fix 10): one [StepAction] per protocol step of [G2Steps.INIT]. The state
 * re-sends of the revive list (whitelist, dashboard, page) come from the ports that own that state.
 */
class InitSequence(
    private val transport: G2Transport,
    private val wallClock: Clock,
    private val utcOffset: (Instant) -> Duration,
    private val ring: () -> BdAddr?,
) {
    fun actions(): Map<ReviveStep, StepAction> = mapOf(
        G2Steps.AUTH to step(ServiceTable.DEV_CONFIG, BOTH, Reply.Required) { DevCfgMessages.auth(it) },
        G2Steps.PIPE_ROLE to step(ServiceTable.DEV_CONFIG, RIGHT, Reply.Required) { DevCfgMessages.pipeRole(it) },
        // The left lens's time sync is answered on the right link (hardware test 1, fw 2.4.0.24), so on the left
        // it is write-only, as G2CC and MentraOS send it (I110).
        G2Steps.TIME_SYNC to step(ServiceTable.DEV_CONFIG, BOTH, Reply.Required, writeOnlyOnLeft = true) { timeSync(it) },
        // v1 sent these two with an 800 ms timeout and went on without a reply.
        G2Steps.ONBOARDING_FINISH to step(ServiceTable.ONBOARDING, RIGHT, Reply.BestEffort) {
            SystemMessages.onboardingFinish(it)
        },
        G2Steps.SYNC_INFO to step(ServiceTable.SYNC_INFO, RIGHT, Reply.BestEffort) { SystemMessages.syncInfoRequest(it) },
        // G2_BLE_PROTOCOL.md §10 reads the reply's f2 as a glasses-side counter, not our msgId, so the reply may
        // never match; v1 also went on without it (800 ms). Required again once capture C1 shows the echo.
        G2Steps.DEVICE_INFO to step(ServiceTable.G2_SETTING, RIGHT, Reply.BestEffort) { SettingMessages.basicInfoRequest(it) },
        G2Steps.RING_REGISTER to ringStep(),
    )

    /**
     * The native-mode watchdog probe ([G2Probes.TIME_SYNC]): a time sync, answered on `80-00` (§4 step 3). Its
     * only side effect is setting the glasses' clock to the current time again.
     */
    fun timeSyncProbe(): G2Request =
        G2Request(ServiceTable.DEV_CONFIG, Lens.Right, purpose = FramePurpose.Probe, build = ::timeSync)

    private fun timeSync(msgId: Int): ByteArray {
        val now = wallClock.now()
        val quarters = (utcOffset(now).inWholeSeconds / SECONDS_PER_QUARTER_HOUR).roundToInt()
        return DevCfgMessages.timeSync(msgId, now.epochSeconds, quarters)
    }

    private fun ringStep(): StepAction = action@{ lens ->
        val addr = ring() ?: return@action StepOutcome.Skipped("no ring paired")
        step(ServiceTable.DEV_CONFIG, RIGHT, Reply.BestEffort) { DevCfgMessages.ringConnectInfo(it, addr) }(lens)
    }

    private enum class Reply { Required, BestEffort }

    private fun step(
        sid: Int,
        lenses: Set<Lens>,
        reply: Reply,
        writeOnlyOnLeft: Boolean = false,
        build: (Int) -> ByteArray,
    ): StepAction = action@{ lens ->
        if (lens !in lenses) return@action StepOutcome.Skipped("not sent to the $lens lens")
        val writeOnly = writeOnlyOnLeft && lens == Lens.Left
        val request = if (writeOnly) {
            // Passes once written; a write failure still fails the step.
            G2Request(sid, lens, ReplyKey.None, purpose = FramePurpose.Init, build = build)
        } else {
            G2Request(sid, lens, timeout = STEP_TIMEOUT, purpose = FramePurpose.Init, build = build)
        }
        // Only the right (master) lens is known to answer service requests (PROTOCOL_NATIVE.md §0.2), and the
        // official prelude runs on the right lens only (G2_BLE_PROTOCOL.md §4): a silent left lens is no failure.
        val required = reply == Reply.Required && lens == Lens.Right
        when (val r = transport.send(request)) {
            is G2Reply.Replied -> ReplyCheck.error(r.inbound)?.let { StepOutcome.Failed(it.detail) } ?: StepOutcome.Passed
            G2Reply.Written -> StepOutcome.Passed
            G2Reply.TimedOut ->
                if (required) StepOutcome.Failed("no reply within $STEP_TIMEOUT")
                else StepOutcome.Skipped("no reply within $STEP_TIMEOUT (best effort)")
            is G2Reply.Failed -> StepOutcome.Failed(r.result.toString())
        }
    }

    companion object {
        /**
         * How long a prelude step waits for its reply. Official acks take 36-525 ms (§9) and v1 waited 0.8-3 s;
         * unverified on hardware with this app.
         */
        val STEP_TIMEOUT = 3.seconds

        private val BOTH = setOf(Lens.Left, Lens.Right)
        private val RIGHT = setOf(Lens.Right)
        private const val SECONDS_PER_QUARTER_HOUR = 900.0
    }
}
