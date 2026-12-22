package net.prototux.dotlens.core.device

import kotlinx.coroutines.flow.Flow
import kotlin.time.Instant

/** Plain text on the glasses, paged by the device. */
interface TextPort : Port {
    suspend fun show(text: String): PortResult
    suspend fun clear(): PortResult

    companion object Key : PortKey<TextPort>("text")
}

data class GlassesNotification(
    val id: Long,
    val appId: String,
    val appName: String,
    val title: String,
    val body: String,
    val postedAt: Instant,
    val subtitle: String? = null,
)

data class NotificationApp(val appId: String, val name: String, val enabled: Boolean)

/**
 * How the glasses show a notification that reaches them (G2: NOTIFICATION_CTRL, SID 4 cmd 1). The firmware
 * drops every notification while its notification switch is off and shows none on its own while auto display is
 * off (openCFW `service_android_notify.c`, `service_ancc.c`); that state is in RAM, so it is sent on every connect.
 */
data class NotificationDisplay(
    val autoDisplay: Boolean = true,
    /** How long a notification stays up; the official app sends 5. */
    val displaySeconds: Int = DEFAULT_SECONDS,
    /** With it on the firmware also holds back popups while an app is in front (inferred from openCFW). */
    val doNotDisturb: Boolean = false,
) {
    companion object {
        const val DEFAULT_SECONDS = 5
    }
}

interface NotificationPort : Port {
    suspend fun notify(n: GlassesNotification): PortResult

    /** The user dismissed notification [id] ([GlassesNotification.id]) on the phone. */
    suspend fun remove(id: Long): PortResult = PortResult.Unsupported

    /**
     * Which apps the glasses may show (G2: the `notify_whitelist.json` file push, `G2_BLE_PROTOCOL.md` §8). The
     * app's own id ([OWN_APP_ID], the test notification) is always allowed too.
     */
    suspend fun setAllowed(apps: List<NotificationApp>): PortResult

    /** Lets every app through on the glasses' side (G2: whitelistDisable = 1); the phone still filters. */
    suspend fun allowAllApps(): PortResult = PortResult.Unsupported

    /** Sets [NotificationDisplay] now and on every later connect. */
    suspend fun setDisplay(display: NotificationDisplay): PortResult = PortResult.Unsupported

    companion object Key : PortKey<NotificationPort>("notification") {
        /** The app id this app's own notifications (the test notification) carry. */
        const val OWN_APP_ID = "net.prototux.dotlens"
    }
}

/** Raw frames for debugging and the `dotlens` CLI; never used by features. */
class RawFrame(val channel: Int, val payload: ByteArray, val lens: Lens?) {
    override fun equals(other: Any?): Boolean =
        other is RawFrame && other.channel == channel && other.lens == lens && other.payload.contentEquals(payload)

    override fun hashCode(): Int = (31 * channel + (lens?.hashCode() ?: 0)) * 31 + payload.contentHashCode()
    override fun toString(): String = "RawFrame(channel=$channel, lens=$lens, ${payload.size} B)"
}

interface RawPort : Port {
    val frames: Flow<RawFrame>

    /** [frame.lens] null lets the driver choose (G2: the right lens). */
    suspend fun send(frame: RawFrame): PortResult

    companion object Key : PortKey<RawPort>("raw")
}
