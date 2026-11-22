package net.prototux.nothingeven.device.g2.ports

import kotlin.time.Duration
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
import net.prototux.nothingeven.core.device.NotificationPort
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.link.FramePurpose
import net.prototux.nothingeven.device.g2.link.StepAction
import net.prototux.nothingeven.device.g2.link.StepOutcome
import net.prototux.nothingeven.device.g2.protocol.CivilTime
import net.prototux.nothingeven.device.g2.protocol.FileService
import net.prototux.nothingeven.device.g2.protocol.NotificationJson
import net.prototux.nothingeven.device.g2.protocol.ServiceTable
import net.prototux.nothingeven.device.g2.transport.G2Reply
import net.prototux.nothingeven.device.g2.transport.G2Request
import net.prototux.nothingeven.device.g2.transport.G2Transport
import net.prototux.nothingeven.device.g2.transport.ReplyKey
import net.prototux.nothingeven.device.g2.transport.toPortResult

/**
 * [NotificationPort]: both the notification and the app whitelist are JSON files pushed over the Even File
 * Service to the right lens (`PROTOCOL_NATIVE.md` §10). One transfer at a time.
 */
class G2NotificationPort(
    private val transport: G2Transport,
    private val utcOffset: (Instant) -> Duration,
    private val timeout: Duration,
    private val timeSource: TimeSource = TimeSource.Monotonic,
) : NotificationPort {
    private val lock = Mutex()
    private var whitelist: ByteArray? = null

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
        val allowed = apps.filter { it.enabled }.map { it.appId to it.name }
        if (allowed.size > NotificationJson.WHITELIST_MAX) {
            return PortResult.Rejected(null, "the glasses keep at most ${NotificationJson.WHITELIST_MAX} apps")
        }
        val file = NotificationJson.whitelist(allowed)
        val result = transfer(FileService.TYPE_WHITELIST, file)
        if (result == PortResult.Ok) whitelist = file
        return result
    }

    /** Revive step: re-push the last whitelist on the new connection. */
    val reviveWhitelist: StepAction = revive@{ lens ->
        lock.withLock { timedOutAt = null }
        val file = whitelist ?: return@revive StepOutcome.Skipped("no whitelist set")
        if (lens != Lens.Right) return@revive StepOutcome.Skipped("file service is on the right lens")
        when (val r = transfer(FileService.TYPE_WHITELIST, file, FramePurpose.Init)) {
            PortResult.Ok -> StepOutcome.Passed
            else -> StepOutcome.Failed(r.toString())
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
        fun req(sid: Int, reply: ReplyKey, bytes: ByteArray) =
            G2Request(sid, Lens.Right, reply, timeout.takeIf { reply != ReplyKey.None }, GROUP, purpose) { bytes }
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
    }
}
