package net.prototux.dotlens.device.g1.ports

import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.prototux.dotlens.core.device.GlassesNotification
import net.prototux.dotlens.core.device.Lens
import net.prototux.dotlens.core.device.NotificationApp
import net.prototux.dotlens.core.device.NotificationDisplay
import net.prototux.dotlens.core.device.NotificationPort
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.device.g1.G1Frames
import net.prototux.dotlens.device.g1.G1Op
import net.prototux.dotlens.device.g1.G1Text
import net.prototux.dotlens.device.g1.G1Transport

/**
 * Notifications go to the left arm only, as in the official app. The glasses drop those whose app is not on their
 * list, so the list holds this app alone and every notification is sent as ours, with the real app as its display
 * name (as MentraOS does). Which apps may show is decided on the phone.
 */
internal class G1NotificationPort(private val transport: G1Transport, private val utcOffset: (Instant) -> Duration) : NotificationPort {
    private val lock = Mutex()

    /** The numbers the glasses know the last notifications by, oldest first. */
    private val sent = LinkedHashMap<Long, Int>()
    private var last = 0

    @Volatile
    private var display: NotificationDisplay? = null

    override suspend fun notify(n: GlassesNotification): PortResult {
        val id = lock.withLock {
            // From the clock, so a restart of the app does not reuse the numbers of what the glasses still list.
            last = maxOf(last + 1, (n.postedAt.epochSeconds and MAX_ID).toInt()).takeIf { it > 0 } ?: 1
            sent.remove(n.id)
            sent[n.id] = last
            if (sent.size > REMEMBERED) sent.remove(sent.keys.first())
            last
        }
        return transport.one(Lens.Left, G1Frames.notification(json(n, id)))
    }

    override suspend fun remove(id: Long): PortResult {
        val number = lock.withLock { sent.remove(id) } ?: return PortResult.Ok
        return transport.post(Lens.Left, G1Frames.bytes(G1Op.NOTIFICATION_GONE, number ushr 24, number ushr 16, number ushr 8, number))
    }

    override suspend fun setAllowed(apps: List<NotificationApp>): PortResult = PortResult.Ok
    override suspend fun allowAllApps(): PortResult = PortResult.Ok

    override suspend fun setDisplay(display: NotificationDisplay): PortResult {
        this.display = display
        return transport.both(frame(display))
    }

    suspend fun revive(lens: Lens): PortResult {
        val shown = display?.let { transport.revive(lens, listOf(frame(it))) } ?: PortResult.Ok
        return if (lens == Lens.Left) transport.revive(lens, G1Frames.whitelist(WHITELIST)) else shown
    }

    /** With automatic display off, or nobody to be disturbed, they wait for the wearer to look up. */
    private fun frame(d: NotificationDisplay) =
        G1Frames.bytes(G1Op.NOTIFICATION_DISPLAY, if (d.autoDisplay && !d.doNotDisturb) 1 else 0, d.displaySeconds.coerceIn(1, MAX_SECONDS))

    private fun json(n: GlassesNotification, id: Int): String {
        val date = (n.postedAt + utcOffset(n.postedAt)).toString().take(DATE_TIME).replace('T', ' ')
        return """{"ncs_notification":{"msg_id":$id,"action":0,"app_identifier":${quote(NotificationPort.OWN_APP_ID, SHORT)},""" +
            """"title":${quote(n.title, SHORT)},"subtitle":${quote(n.subtitle.orEmpty(), SHORT)},"message":${quote(n.body, BODY)},""" +
            """"time_s":${n.postedAt.epochSeconds},"date":"$date","display_name":${quote(n.appName, SHORT)}}}"""
    }

    private fun quote(s: String, max: Int): String = buildString {
        append('"')
        for (c in G1Text.field(s, max).decodeToString()) {
            if (c == '"' || c == '\\') append('\\')
            append(c)
        }
        append('"')
    }

    private companion object {
        const val MAX_ID = 0x3FFFFFFFL
        const val REMEMBERED = 100

        /** `yyyy-MM-ddTHH:mm:ss` */
        const val DATE_TIME = 19

        /** The firmware's own field sizes. */
        const val SHORT = 31
        const val BODY = 255
        const val MAX_SECONDS = 60

        const val WHITELIST = """{"calendar_enable":false,"call_enable":false,"msg_enable":false,"ios_mail_enable":false,""" +
            """"app":{"list":[{"id":"${NotificationPort.OWN_APP_ID}","name":"DotLens"}],"enable":true}}"""
    }
}
