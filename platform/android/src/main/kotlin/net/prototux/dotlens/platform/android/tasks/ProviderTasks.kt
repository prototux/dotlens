package net.prototux.nothingeven.platform.android.tasks

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.tasks.TaskBackend
import net.prototux.nothingeven.core.providers.tasks.TaskRecord
import net.prototux.nothingeven.core.providers.tasks.TaskWrite
import net.prototux.nothingeven.core.providers.tasks.readOnlyFailure
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock

/**
 * QuickList tasks in an Android tasks provider (D30), synced to CalDAV by DAVx5. [listId] picks the list; null
 * takes the provider's first writable one. Content providers have no conditional update, so a write reads the row
 * again first: another modification time than the copy the caller read is a conflict, and the stored copy wins.
 */
internal class ProviderTasks(
    private val rows: TaskRows,
    private val contract: TaskContract,
    private val listId: Long?,
    private val clock: Clock = Clock.System,
    private val io: CoroutineContext = Dispatchers.IO,
) : TaskBackend {
    override val name: String = contract.label

    override suspend fun list(): ProviderResult<List<TaskRecord>> = call {
        val list = targetList() ?: return@call ProviderResult.Failed(noList())
        val (selection, args) = contract.selection(list)
        val found = rows.query(contract.queryUri(list), contract.taskColumns, selection, args).mapNotNull(contract::record)
        ProviderResult.Ok(found)
    }

    override suspend fun add(title: String): TaskWrite = write {
        val list = targetList() ?: return@write TaskWrite.Failed(noList())
        val id = rows.insert(contract.tasksUri, contract.insertValues(title, list))
            ?: return@write TaskWrite.Failed(ProviderError.Source("${contract.label} did not add the task"))
        read(id)?.let { TaskWrite.Saved(it) } ?: TaskWrite.Failed(ProviderError.Source("${contract.label} lost the new task"))
    }

    override suspend fun setDone(task: TaskRecord, done: Boolean): TaskWrite = change(task) { contract.doneValues(done, clock.now()) }

    override suspend fun rename(task: TaskRecord, title: String): TaskWrite = change(task) { contract.titleValues(title) }

    override suspend fun delete(task: TaskRecord): TaskWrite = write {
        val id = task.id.toLongOrNull() ?: return@write TaskWrite.Conflict(null)
        val now = read(id) ?: return@write TaskWrite.Saved(task)
        if (now.version != task.version) return@write TaskWrite.Conflict(now)
        rows.delete(contract.taskUri(id))
        TaskWrite.Saved(task)
    }

    private suspend fun change(task: TaskRecord, values: () -> Map<String, Any?>): TaskWrite = write {
        if (task.readOnly) return@write readOnlyFailure(task)
        val id = task.id.toLongOrNull() ?: return@write TaskWrite.Conflict(null)
        val now = read(id) ?: return@write TaskWrite.Conflict(null)
        if (now.version != task.version) return@write TaskWrite.Conflict(now)
        if (rows.update(contract.taskUri(id), values()) == 0) return@write TaskWrite.Conflict(read(id))
        read(id)?.let { TaskWrite.Saved(it) } ?: TaskWrite.Conflict(null)
    }

    private fun read(id: Long): TaskRecord? = rows.query(contract.taskUri(id), contract.taskColumns).firstOrNull()?.let(contract::record)

    private fun targetList(): Long? = listId ?: contract.writableLists(rows.query(contract.listsUri, contract.listColumns)).firstOrNull()?.first

    private fun noList() = ProviderError.Source("${contract.label} has no task list we may write to")

    private suspend fun <T> call(block: suspend () -> ProviderResult<T>): ProviderResult<T> = withContext(io) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ProviderResult.Failed(failure(e))
        }
    }

    private suspend fun write(block: suspend () -> TaskWrite): TaskWrite = withContext(io) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            TaskWrite.Failed(failure(e))
        }
    }

    /** SecurityException: the permission is missing; UnsupportedOperationException: a read-only Tasks.org list. */
    private fun failure(e: Exception) = ProviderError.Source(
        when (e) {
            is SecurityException -> "${contract.label}: permission to read and write tasks is not granted"
            is UnsupportedOperationException -> "${contract.label}: this list is read-only"
            else -> "${contract.label}: ${e::class.simpleName}"
        },
    )
}
