package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.tasks.TaskBackend
import net.prototux.nothingeven.core.providers.tasks.TaskRecord
import net.prototux.nothingeven.core.providers.tasks.TaskWrite
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.QuickListBackend
import net.prototux.nothingeven.ui.graph.TaskAppStatus
import net.prototux.nothingeven.ui.graph.TaskItem
import net.prototux.nothingeven.ui.model.CalDavAccount
import net.prototux.nothingeven.ui.model.QuickListBackendId
import net.prototux.nothingeven.ui.model.TaskProviderApp

/**
 * The QuickList screen on the back-end `[quicklist]` names ([backend], the same one the glasses' list follows).
 * The list is read on [refresh] and after each change made here. [testAccount] makes one request with the typed
 * account ([testCalDav]); the Android task apps come from the platform ([readTaskApps], [askAccess]).
 */
class LiveQuickList(
    private val backend: suspend () -> TaskBackend?,
    override val backends: Set<QuickListBackendId>,
    private val testCalDav: suspend (url: String, username: String, password: String?) -> ProviderResult<String>,
    private val readTaskApps: suspend () -> List<TaskAppStatus> = { emptyList() },
    private val askAccess: suspend (TaskProviderApp) -> Outcome = { Outcome.Unsupported("there are no task apps on this platform") },
) : QuickListBackend {
    private val records = MutableStateFlow<List<TaskRecord>>(emptyList())
    private val shown = MutableStateFlow<List<TaskItem>>(emptyList())
    private val lastProblem = MutableStateFlow<String?>(null)
    private val apps = MutableStateFlow<List<TaskAppStatus>>(emptyList())

    override val items: StateFlow<List<TaskItem>> = shown.asStateFlow()
    override val problem: StateFlow<String?> = lastProblem.asStateFlow()
    override val taskApps: StateFlow<List<TaskAppStatus>> = apps.asStateFlow()

    override suspend fun refresh(): Outcome {
        apps.value = readTaskApps()
        val b = backend() ?: return failed(NOT_SET_UP)
        return when (val r = b.list()) {
            is ProviderResult.Ok -> Outcome.Ok().also { show(r.value) }
            is ProviderResult.Failed -> failed("${b.name}: ${r.error.message}")
        }
    }

    override suspend fun add(title: String): Outcome {
        val b = backend() ?: return failed(NOT_SET_UP)
        return written(b, b.add(title))
    }

    override suspend fun setDone(id: String, done: Boolean): Outcome {
        val b = backend() ?: return failed(NOT_SET_UP)
        val task = find(id) ?: return unknown(id)
        return written(b, b.setDone(task, done))
    }

    override suspend fun delete(id: String): Outcome {
        val b = backend() ?: return failed(NOT_SET_UP)
        val task = find(id) ?: return unknown(id)
        return written(b, b.delete(task))
    }

    override suspend fun testAccount(account: CalDavAccount, password: String?): Outcome {
        if (account.url.isBlank()) return Outcome.Failed("Type the task list's URL first")
        return when (val r = testCalDav(account.url.trim(), account.username.trim(), password?.takeIf { it.isNotEmpty() })) {
            is ProviderResult.Ok -> Outcome.Ok(r.value)
            is ProviderResult.Failed -> Outcome.Failed(r.error.message)
        }
    }

    override suspend fun requestAccess(app: TaskProviderApp): Outcome = askAccess(app).also { apps.value = readTaskApps() }

    /** A change the back-end refused as stale reads the list again, so the next try starts from its copy. */
    private suspend fun written(b: TaskBackend, w: TaskWrite): Outcome = when (w) {
        is TaskWrite.Saved -> refresh()
        is TaskWrite.Conflict -> Outcome.Failed("The task changed on ${b.name} since it was read; the list is read again").also { refresh() }
        is TaskWrite.Failed -> failed("${b.name}: ${w.error.message}")
    }

    private suspend fun find(id: String): TaskRecord? = records.value.firstOrNull { it.id == id }
        ?: run { refresh(); records.value.firstOrNull { it.id == id } }

    private fun show(list: List<TaskRecord>) {
        records.value = list
        shown.value = list.sortedBy { it.done }.map { TaskItem(it.id, it.title, it.done, it.due) }
        lastProblem.value = null
    }

    private fun failed(why: String) = Outcome.Failed(why).also { lastProblem.value = why }

    private fun unknown(id: String) = Outcome.Failed("No task $id; refresh the list")

    private companion object {
        const val NOT_SET_UP = "No QuickList back-end is set up, or it cannot be opened; see the settings below"
    }
}
