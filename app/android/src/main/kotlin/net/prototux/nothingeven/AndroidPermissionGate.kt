package net.prototux.nothingeven

import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import net.prototux.nothingeven.platform.android.notify.PhoneNotificationListener
import net.prototux.nothingeven.platform.android.permissions.Permission
import net.prototux.nothingeven.platform.android.permissions.granted
import net.prototux.nothingeven.platform.android.permissions.notificationListenerGranted
import net.prototux.nothingeven.platform.android.permissions.notificationListenerSettings
import net.prototux.nothingeven.platform.android.permissions.runtimePermissions
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.PermissionGate
import net.prototux.nothingeven.ui.graph.PermissionItem
import net.prototux.nothingeven.ui.graph.PermissionTexts

/**
 * The first-run flow's permissions on Android: the link's runtime permissions, the optional feature ones and
 * notification access. A runtime prompt needs the visible Activity, which sets [prompt] while started and calls
 * [answered] from its result callback.
 */
internal class AndroidPermissionGate(private val app: Context) : PermissionGate {
    private val listener = ComponentName(app, PhoneNotificationListener::class.java)
    private val state = MutableStateFlow(read())
    override val items: StateFlow<List<PermissionItem>> = state.asStateFlow()

    /** Shows the system prompt for one permission (main thread); null while no Activity is visible. */
    @Volatile
    var prompt: ((String) -> Unit)? = null

    @Volatile
    private var pending: CompletableDeferred<Unit>? = null

    override suspend fun request(id: String): Outcome {
        if (id == PermissionTexts.NOTIFICATION_ACCESS) {
            return try {
                app.startActivity(notificationListenerSettings(listener))
                Outcome.Ok("Turn on NothingEven in the list, then come back")
            } catch (e: android.content.ActivityNotFoundException) {
                Outcome.Failed("This phone has no notification access page")
            }
        }
        val show = prompt ?: return Outcome.Failed("Open the app to answer the permission prompt")
        val answer = CompletableDeferred<Unit>().also { pending = it }
        withContext(Dispatchers.Main) { show(id) }
        answer.await()
        refresh()
        return if (granted(app, id)) Outcome.Ok() else Outcome.Failed("Not allowed; you can change it later in the system settings")
    }

    /** The system prompt closed (allowed or not). */
    fun answered() {
        pending?.complete(Unit)
        pending = null
    }

    override suspend fun refresh() {
        state.value = read()
    }

    private fun read(): List<PermissionItem> =
        (runtimePermissions() + OPTIONAL).map { PermissionTexts.item(it, granted(app, it)) } +
            PermissionTexts.item(PermissionTexts.NOTIFICATION_ACCESS, notificationListenerGranted(app, listener))

    private companion object {
        val OPTIONAL = listOf(Permission.RECORD_AUDIO, Permission.ACCESS_FINE_LOCATION, Permission.READ_CALENDAR)
    }
}
