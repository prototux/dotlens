package net.prototux.nothingeven.ui.graph

import kotlinx.coroutines.flow.StateFlow
import net.prototux.nothingeven.ui.model.CalDavAccount
import net.prototux.nothingeven.ui.model.QuickListBackendId
import net.prototux.nothingeven.ui.model.TaskProviderApp
import kotlin.time.Instant

data class TaskItem(val id: String, val title: String, val done: Boolean, val due: Instant? = null)

/** An Android task app as found on this phone. */
data class TaskAppStatus(val app: TaskProviderApp, val installed: Boolean, val permitted: Boolean)

/** QuickList on the back-end in the settings; the glasses' list follows it. */
interface QuickListBackend {
    /** Back-ends this platform can run (the Android task apps only on Android). */
    val backends: Set<QuickListBackendId>

    /** Open items first, then done ones. */
    val items: StateFlow<List<TaskItem>>

    /** Why the last read or sync failed, else null. */
    val problem: StateFlow<String?>

    suspend fun add(title: String): Outcome
    suspend fun setDone(id: String, done: Boolean): Outcome
    suspend fun delete(id: String): Outcome
    suspend fun refresh(): Outcome

    /** One request to [account] with [password], or the stored password when null. */
    suspend fun testAccount(account: CalDavAccount, password: String?): Outcome

    /** Empty off Android. */
    val taskApps: StateFlow<List<TaskAppStatus>>

    /** Asks Android for the app's read and write task permissions. */
    suspend fun requestAccess(app: TaskProviderApp): Outcome
}
