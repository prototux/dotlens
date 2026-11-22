package net.prototux.nothingeven.core.providers.tasks

import net.prototux.nothingeven.core.data.notes.RowWrite
import net.prototux.nothingeven.core.data.quicklist.QuickListRepository
import net.prototux.nothingeven.core.data.quicklist.StoredTask
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderResult
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock

/** QuickList tasks in this app's database (D30 `local`); [TaskRecord.id] is the row id, the version its revision. */
class LocalTasks(private val repo: QuickListRepository, private val clock: Clock = Clock.System) : TaskBackend {
    override val name: String = "this device"

    override suspend fun list(): ProviderResult<List<TaskRecord>> = try {
        ProviderResult.Ok(repo.all().map(::record))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ProviderResult.Failed(ProviderError.Source("database: ${e::class.simpleName}"))
    }

    override suspend fun add(title: String): TaskWrite = write { TaskWrite.Saved(record(repo.add(title, clock.now()))) }

    override suspend fun setDone(task: TaskRecord, done: Boolean): TaskWrite = change(task) { id, rev -> repo.update(id, rev, task.title, done, clock.now()) }

    override suspend fun rename(task: TaskRecord, title: String): TaskWrite = change(task) { id, rev -> repo.update(id, rev, title, task.done, clock.now()) }

    override suspend fun delete(task: TaskRecord): TaskWrite = change(task) { id, rev -> repo.delete(id, rev) }

    private suspend fun change(task: TaskRecord, op: suspend (Long, Long) -> RowWrite<StoredTask>): TaskWrite = write {
        val id = task.id.toLongOrNull()
        val revision = task.version?.toLongOrNull()
        if (id == null || revision == null) return@write TaskWrite.Conflict(null)
        when (val r = op(id, revision)) {
            is RowWrite.Done -> TaskWrite.Saved(record(r.row))
            is RowWrite.Stale -> TaskWrite.Conflict(r.current?.let(::record))
        }
    }

    private fun record(s: StoredTask) = TaskRecord(s.id.toString(), s.title, s.done, version = s.revision.toString())

    private suspend fun write(block: suspend () -> TaskWrite): TaskWrite = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        TaskWrite.Failed(ProviderError.Source("database: ${e::class.simpleName}"))
    }
}
