package net.prototux.nothingeven.ui.graph

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One thing the platform must allow before a feature works (Android: a runtime permission, notification access,
 * Bluetooth on). [why] is the sentence the first-run flow shows before the system prompt.
 */
data class PermissionItem(
    /** Stable id the platform understands, e.g. `android.permission.BLUETOOTH_CONNECT`. */
    val id: String,
    val label: String,
    val why: String,
    val granted: Boolean,
    /** Without it the glasses cannot connect at all; the others only turn single features off. */
    val required: Boolean,
    /**
     * The system will not show its prompt again (Android: denied with "don't ask again", or twice); only the app's
     * system settings page can grant it now.
     */
    val blocked: Boolean = false,
)

/** What this platform asks the user for. Desktop needs nothing ([NoPermissions]). */
interface PermissionGate {
    val items: StateFlow<List<PermissionItem>>

    /** Shows the system prompt or settings page for [id]; [items] reflects the answer. Never throws. */
    suspend fun request(id: String): Outcome

    /** Reads every grant again (the user may have changed them in the system settings). */
    suspend fun refresh()

    /** Opens the system settings page where [id] can be granted by hand (for a [PermissionItem.blocked] one). */
    suspend fun openSettings(id: String): Outcome = Outcome.Unsupported("this platform has no settings page for it")
}

/**
 * Asks one permission at a time: a request made while another prompt is up waits for it, and is skipped when the
 * permission was granted meanwhile (two screens asking for the microphone get one prompt). Wraps a platform gate
 * whose system prompt cannot be stacked (Android drops a second `requestPermissions` while one is showing).
 */
class QueuedPermissionGate(private val gate: PermissionGate) : PermissionGate by gate {
    private val turn = Mutex()

    override suspend fun request(id: String): Outcome = turn.withLock {
        if (gate.items.value.any { it.id == id && it.granted }) Outcome.Ok("Already allowed") else gate.request(id)
    }

    override suspend fun openSettings(id: String): Outcome = turn.withLock { gate.openSettings(id) }
}

object NoPermissions : PermissionGate {
    override val items: StateFlow<List<PermissionItem>> = MutableStateFlow(emptyList<PermissionItem>()).asStateFlow()
    override suspend fun request(id: String): Outcome = Outcome.Unsupported("this platform asks for no permissions")
    override suspend fun refresh() = Unit
}

/**
 * The first-run flow's wording for each permission the Android app asks for, so every platform gate shows the
 * same reasons. [NOTIFICATION_ACCESS] is the notification-listener grant, which has no runtime prompt (the gate
 * opens its settings page).
 */
object PermissionTexts {
    const val NOTIFICATION_ACCESS = "notification_access"

    private data class Text(val label: String, val why: String, val required: Boolean)

    private val TEXTS = mapOf(
        "android.permission.BLUETOOTH_SCAN" to Text("Find nearby devices", "To find your glasses and ring when you pair them.", true),
        "android.permission.BLUETOOTH_CONNECT" to Text("Connect to nearby devices", "To talk to the glasses and the ring once they are paired.", true),
        "android.permission.POST_NOTIFICATIONS" to Text("Show notifications", "For the one notification that keeps the glasses connected in the background.", true),
        NOTIFICATION_ACCESS to Text("Notification access", "To show your phone's notifications on the glasses, only for the apps you pick.", false),
        "android.permission.RECORD_AUDIO" to Text("Microphone", "For Even AI, Conversate, Translate and Transcribe when they listen through the phone instead of the glasses.", false),
        "android.permission.ACCESS_FINE_LOCATION" to Text("Location", "For Navigate on the phone's GPS. Your position stays on this device and your own route server.", false),
        "android.permission.READ_CALENDAR" to Text("Calendar", "For the dashboard's calendar widget when it reads the phone's calendar.", false),
    )

    /** [id] with its wording; an id this list does not know keeps its own name and is optional. */
    fun item(id: String, granted: Boolean): PermissionItem {
        val t = TEXTS[id] ?: Text(id.substringAfterLast('.'), "Needed by a feature you turned on.", false)
        return PermissionItem(id, t.label, t.why, granted, t.required)
    }
}
