package net.prototux.nothingeven.core.sim

import net.prototux.nothingeven.core.device.GlassesSettings
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.link.BdAddr

/** What the simulated glasses hold and show; tests assert on this ([GlassesSim.view]). */
data class GlassesView(
    val authenticated: Set<Lens> = emptySet(),
    val timeSync: TimeSync? = null,
    /** R1 the glasses were told about (`91-20`, §4 step 11). */
    val ring: BdAddr? = null,
    val hub: HubPage? = null,
    val dashboard: DashboardView = DashboardView(),
    val settings: GlassesSettings = GlassesSettings(),
    val notifications: NotificationState = NotificationState(),
    /** Files pushed over `c4`/`c5` by path, e.g. `user/notify_whitelist.json` (§8). */
    val files: Map<String, SimFile> = emptyMap(),
    /** Set when an app slot was dropped silently (msgId overflow, Hub session timeout). */
    val slotDrops: Int = 0,
)

/** §4 step 3: epoch seconds and the UTC offset in quarter hours. */
data class TimeSync(val epochSeconds: Long, val utcOffsetQuarters: Int)

/**
 * An EvenHub page (`G2_BLE_PROTOCOL.md` §5, §6.1). [problems] lists broken §7 render rules: the firmware
 * acks such a page but does not paint it properly, so tests should expect it empty.
 */
data class HubPage(val appToken: Int, val containers: Map<Int, HubContainer>, val problems: List<String> = emptyList()) {
    fun text(id: Int): String? = (containers[id] as? HubContainer.Text)?.content
}

sealed interface HubContainer {
    val id: Int
    val name: String
    val captureEvents: Boolean

    data class Text(override val id: Int, override val name: String, override val captureEvents: Boolean, val content: String) :
        HubContainer

    data class ListBox(override val id: Int, override val name: String, override val captureEvents: Boolean, val items: List<String>) :
        HubContainer

    /** [received] counts image bytes pushed so far; [complete] once they reach the announced total. */
    data class Image(
        override val id: Int,
        override val name: String,
        val width: Int,
        val height: Int,
        val received: Int = 0,
        val total: Int = 0,
    ) : HubContainer {
        override val captureEvents: Boolean get() = false
        val complete: Boolean get() = total > 0 && received >= total
    }
}

/**
 * Native dashboard content (`PROTOCOL_NATIVE.md` §2), keyed by slot (`scheduleNum`, `stockNum`, news index).
 * [rejected] counts pushes answered with PARAMETER_ERROR (flag 1).
 */
data class DashboardView(
    val weather: Weather? = null,
    val schedule: Map<Int, ScheduleItem> = emptyMap(),
    val stocks: Map<Int, StockItem> = emptyMap(),
    val news: Map<Int, NewsItem> = emptyMap(),
    val pushes: Int = 0,
    val rejected: Int = 0,
) {
    /** §2.2 rWeatherStatus; [updateTime] is epoch ms. */
    data class Weather(val temperature: Float, val unit: Int, val type: Int, val updateTime: Long)

    /** §2.2 Schedule; [time] is display text such as "10:00 AM". */
    data class ScheduleItem(val id: Int, val title: String, val location: String, val time: String)

    data class StockItem(val code: String, val price: Float?, val changePercent: Float?)

    /** §2.2 AppSendNewsData (cmd 9). */
    data class NewsItem(val id: Int, val title: String, val source: String, val content: String)
}

/** `PROTOCOL_NATIVE.md` §10 NotificationControl and whitelist switch, plus displayed notifications. */
data class NotificationState(
    val enabled: Boolean? = null,
    val autoDisplay: Boolean? = null,
    val displaySeconds: Int? = null,
    val doNotDisturb: Boolean? = null,
    val whitelistDisabled: Boolean? = null,
    /** Raw `android_notification` JSON files received, oldest first (not parsed; unverified layout). */
    val shown: List<String> = emptyList(),
)

class SimFile(val path: String, val bytes: ByteArray) {
    fun text(): String = bytes.decodeToString()

    override fun equals(other: Any?): Boolean = other is SimFile && other.path == path && other.bytes.contentEquals(bytes)

    override fun hashCode(): Int = 31 * path.hashCode() + bytes.contentHashCode()

    override fun toString(): String = "SimFile($path, ${bytes.size} B)"
}
