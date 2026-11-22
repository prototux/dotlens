package net.prototux.nothingeven.core.device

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

interface NotificationPort : Port {
    suspend fun notify(n: GlassesNotification): PortResult

    /** Which apps the glasses may show (G2: the `notify_whitelist.json` file push, `G2_BLE_PROTOCOL.md` §8). */
    suspend fun setAllowed(apps: List<NotificationApp>): PortResult

    companion object Key : PortKey<NotificationPort>("notification")
}

enum class TeleprompterMode { Manual, Auto, Ai }

interface TeleprompterPort : Port {
    /** Current position in characters, as reported by the glasses while a script is up. */
    val position: Flow<Int>

    suspend fun start(script: String, mode: TeleprompterMode): PortResult
    suspend fun stop(): PortResult

    companion object Key : PortKey<TeleprompterPort>("teleprompter")
}

/** Raw frames for debugging and the `ne` CLI; never used by features. */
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
