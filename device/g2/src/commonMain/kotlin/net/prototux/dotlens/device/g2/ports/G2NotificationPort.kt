package net.prototux.nothingeven.device.g2.ports

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.prototux.nothingeven.core.device.GlassesNotification
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.NotificationApp
import net.prototux.nothingeven.core.device.NotificationDisplay
import net.prototux.nothingeven.core.device.NotificationPort
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.link.FramePurpose
import net.prototux.nothingeven.device.g2.link.StepAction
import net.prototux.nothingeven.device.g2.link.StepOutcome
import net.prototux.nothingeven.device.g2.protocol.CivilTime
import net.prototux.nothingeven.device.g2.protocol.FileService
import net.prototux.nothingeven.device.g2.protocol.NotificationJson
import net.prototux.nothingeven.device.g2.protocol.NotificationMessages
import net.prototux.nothingeven.device.g2.protocol.ReplyCheck
import net.prototux.nothingeven.device.g2.protocol.ServiceTable
import net.prototux.nothingeven.device.g2.transport.G2Reply
import net.prototux.nothingeven.device.g2.transport.G2Request
import net.prototux.nothingeven.device.g2.transport.G2Transport
import net.prototux.nothingeven.device.g2.transport.ReplyKey
import net.prototux.nothingeven.device.g2.transport.toPortResult

/**
 * [NotificationPort]: both the notification and the app whitelist are JSON files pushed over the Even File
 * Service to the right lens (`PROTOCOL_NATIVE.md` §10). One transfer at a time.
 *
 * The firmware shows an Android notification only when its notification switch and auto display are on (SID 4
 * NOTIFICATION_CTRL) and the app passes its whitelist (listed, or the whitelist disabled), and acks the file
 * either way (openCFW, notify diagnosis H1). So [reviveControl] sends the control on every connect and
 * [reviveWhitelist] the whitelist switch and file, which always lists [NotificationPort.OWN_APP_ID] (I113).
 */
class G2NotificationPort(
    private val transport: G2Transport,
    private val utcOffset: (Instant) -> Duration,
    private val timeout: Duration,
    private val timeSource: TimeSource = TimeSource.Monotonic,
    private val log: (String) -> Unit = {},
) : NotificationPort {
    private val lock = Mutex()
    private var whitelist: ByteArray? = null

    /** What the glasses' side whitelist should be; null until a feature or the user set it. */
    private var whitelistMode: WhitelistMode? = null
    private var display = NotificationDisplay()

    /** When the last SID 4 control went out: MentraOS keeps 400 ms between two ("verified device requirement"). */
    private var controlSentAt: TimeMark? = null

    private enum class WhitelistMode { Listed, AllApps }

    /**
     * File acks carry no transaction id, so after a timed-out phase a late ack could be taken for the next
     * transfer's. The next transfer therefore starts only [LATE_ACK_WINDOW] after the timeout; a late ack in
     * between matches nothing and is dropped by the host. A revive (a new connection) ends the wait at once.
     * (v1 `G2Session.fileTransfer` reconnected instead; blocking until a revive stalled a stable link for good.)
     */
    private var timedOutAt: TimeMark? = null

    override suspend fun notify(n: GlassesNotification): PortResult {
        val content = NotificationJson.Content(
            msgId = n.id,
            appId = n.appId,
            displayName = n.appName,
            title = n.title,
            subtitle = n.subtitle.orEmpty(),
            message = n.body,
            epochSeconds = n.postedAt.epochSeconds,
            localDate = CivilTime.of(n.postedAt, utcOffset(n.postedAt)).compact(),
        )
        return transfer(FileService.TYPE_NOTIFICATION, NotificationJson.notification(content))
    }

    override suspend fun setAllowed(apps: List<NotificationApp>): PortResult {
        val own = NotificationPort.OWN_APP_ID
        val allowed = apps.filter { it.enabled && it.appId != own }.map { it.appId to it.name } + (own to OWN_APP_NAME)
        if (allowed.size > NotificationJson.WHITELIST_MAX) {
            return PortResult.Rejected(null, "the glasses keep at most ${NotificationJson.WHITELIST_MAX - 1} apps")
        }
        val file = NotificationJson.whitelist(allowed)
        whitelistControl(disable = false, FramePurpose.Content)
        val result = transfer(FileService.TYPE_WHITELIST, file)
        if (result == PortResult.Ok) {
            whitelist = file
            whitelistMode = WhitelistMode.Listed
        }
        return result
    }

    override suspend fun allowAllApps(): PortResult {
        val r = whitelistControl(disable = true, FramePurpose.Content)
        if (r == PortResult.Ok) whitelistMode = WhitelistMode.AllApps
        return r
    }

    override suspend fun setDisplay(display: NotificationDisplay): PortResult {
        this.display = display
        return control(FramePurpose.Content)
    }

    /** Revive step: the notification switch, auto display, time and DND again (the firmware keeps them in RAM). */
    val reviveControl: StepAction = revive@{ lens ->
        if (lens != Lens.Right) return@revive StepOutcome.Skipped("notifications are driven on the right lens")
        when (val r = control(FramePurpose.Init)) {
            // Not a gate (MentraOS treats the control as submitted): only a write that never went out fails.
            PortResult.NotConnected, PortResult.Cancelled -> StepOutcome.Failed(r.toString())
            else -> StepOutcome.Passed
        }
    }

    /** Revive step: the whitelist switch, then the last whitelist file, on the new connection. */
    val reviveWhitelist: StepAction = revive@{ lens ->
        lock.withLock { timedOutAt = null }
        if (lens != Lens.Right) return@revive StepOutcome.Skipped("file service is on the right lens")
        when (whitelistMode) {
            null -> StepOutcome.Skipped("no whitelist set")
            WhitelistMode.AllApps -> {
                whitelistControl(disable = true, FramePurpose.Init)
                StepOutcome.Passed
            }
            WhitelistMode.Listed -> {
                whitelistControl(disable = false, FramePurpose.Init)
                val file = whitelist ?: return@revive StepOutcome.Skipped("no whitelist set")
                when (val r = transfer(FileService.TYPE_WHITELIST, file, FramePurpose.Init)) {
                    PortResult.Ok -> StepOutcome.Passed
                    else -> StepOutcome.Failed(r.toString())
                }
            }
        }
    }

    private suspend fun control(purpose: FramePurpose): PortResult =
        sendControl("notification control", purpose) { NotificationMessages.control(it, display) }

    private suspend fun whitelistControl(disable: Boolean, purpose: FramePurpose): PortResult =
        sendControl("whitelist switch", purpose) { NotificationMessages.whitelistControl(it, disable) }

    /** A SID 4 control: no reply in time counts as sent (as MentraOS), an error reply is logged and returned. */
    private suspend fun sendControl(what: String, purpose: FramePurpose, build: (Int) -> ByteArray): PortResult {
        controlSentAt?.let { delay(CONTROL_GAP - it.elapsedNow()) }
        val reply = transport.send(G2Request(ServiceTable.NOTIFICATION, Lens.Right, timeout = timeout, purpose = purpose, build = build))
        controlSentAt = timeSource.markNow()
        return when (reply) {
            G2Reply.TimedOut -> PortResult.Ok.also { log("notifications: no reply to the $what (taken as sent)") }
            is G2Reply.Replied -> ReplyCheck.error(reply.inbound)?.let {
                log("notifications: the glasses refused the $what: ${it.detail}")
                PortResult.Rejected(it.code, it.detail)
            } ?: PortResult.Ok
            else -> reply.toPortResult()
        }
    }

    private suspend fun transfer(type: Int, content: ByteArray, purpose: FramePurpose = FramePurpose.Content): PortResult =
        lock.withLock {
            timedOutAt?.let { delay(LATE_ACK_WINDOW - it.elapsedNow()) }
            timedOutAt = null
            for (request in phases(type, content, purpose)) {
                val reply = transport.send(request)
                if (reply == G2Reply.TimedOut) timedOutAt = timeSource.markNow()
                val result = reply.toPortResult()
                if (result != PortResult.Ok) return result
            }
            PortResult.Ok
        }

    private fun phases(type: Int, content: ByteArray, purpose: FramePurpose): List<G2Request> {
        // A phase's timeout runs from its first write, not from the submit: queued behind a slow EvenHub frame on
        // the right lens it would otherwise expire before it is sent (notify diagnosis H3).
        fun req(sid: Int, reply: ReplyKey, bytes: ByteArray) =
            G2Request(sid, Lens.Right, reply, timeout.takeIf { reply != ReplyKey.None }, GROUP, purpose, timeoutFromWrite = true) { bytes }
        return listOf(
            req(ServiceTable.FILE_CMD, ReplyKey.FilePhase(FileService.PHASE_START), FileService.start(type, content)),
            req(ServiceTable.FILE_CMD, ReplyKey.None, FileService.DATA_BEGIN),
            req(ServiceTable.FILE_DATA, ReplyKey.FilePhase(FileService.PHASE_DATA), content),
            req(ServiceTable.FILE_CMD, ReplyKey.FilePhase(FileService.PHASE_CHECK), FileService.CHECK),
        )
    }

    companion object {
        /**
         * How long after a timed-out phase its ack may still arrive: a body block of up to ~5 s (g2cc fix 4).
         * Our value, unverified on hardware.
         */
        val LATE_ACK_WINDOW = 5.seconds

        private const val GROUP = "file-transfer"
        private const val OWN_APP_NAME = "NothingEven"

        /** Between two SID 4 controls (MentraOS `G2.kt`, "verified device requirement between control commands"). */
        val CONTROL_GAP = 400.milliseconds
    }
}
