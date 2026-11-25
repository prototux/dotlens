package net.prototux.nothingeven.core.features.quicklist

import kotlinx.coroutines.flow.MutableSharedFlow
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.quicklist.QuickListEntry
import net.prototux.nothingeven.core.device.quicklist.QuickListPort
import net.prototux.nothingeven.core.device.quicklist.QuickListTick
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.tasks.TaskBackend
import net.prototux.nothingeven.core.providers.tasks.TaskRecord
import net.prototux.nothingeven.core.providers.tasks.TaskWrite

class FakeQuickListPort : QuickListPort {
    override val capacity = 20
    val shows = mutableListOf<List<QuickListEntry>>()
    override val ticks = MutableSharedFlow<QuickListTick>(extraBufferCapacity = 16)

    override suspend fun show(entries: List<QuickListEntry>): PortResult = PortResult.Ok.also { shows += entries }
    override suspend fun change(entry: QuickListEntry): PortResult = PortResult.Ok
}

/** Tasks in memory with a revision per task; [edit] changes one as another client would. */
class FakeTaskBackend(vararg titles: String) : TaskBackend {
    override val name = "fake"
    val tasks = titles.mapIndexed { i, t -> TaskRecord("id$i", t, false, version = "1") }.toMutableList()
    var lists = 0

    override suspend fun list(): ProviderResult<List<TaskRecord>> = ProviderResult.Ok(tasks.toList()).also { lists++ }

    override suspend fun add(title: String): TaskWrite =
        TaskRecord("id${tasks.size}", title, false, version = "1").also { tasks += it }.let { TaskWrite.Saved(it) }

    override suspend fun setDone(task: TaskRecord, done: Boolean) = write(task) { it.copy(done = done) }
    override suspend fun rename(task: TaskRecord, title: String) = write(task) { it.copy(title = title) }
    override suspend fun delete(task: TaskRecord): TaskWrite = TaskWrite.Saved(task).also { tasks.removeAll { it.id == task.id } }

    fun edit(id: String, change: (TaskRecord) -> TaskRecord) {
        val i = tasks.indexOfFirst { it.id == id }
        tasks[i] = change(tasks[i]).let { it.copy(version = ((it.version?.toInt() ?: 0) + 1).toString()) }
    }

    private fun write(task: TaskRecord, change: (TaskRecord) -> TaskRecord): TaskWrite {
        val i = tasks.indexOfFirst { it.id == task.id }
        if (i < 0) return TaskWrite.Conflict(null)
        if (tasks[i].version != task.version) return TaskWrite.Conflict(tasks[i])
        edit(task.id, change)
        return TaskWrite.Saved(tasks[i])
    }
}
