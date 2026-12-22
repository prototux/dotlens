package net.prototux.dotlens.core.features.quicklist

import net.prototux.dotlens.core.providers.ProviderResult
import net.prototux.dotlens.core.providers.tasks.TaskBackend
import net.prototux.dotlens.core.providers.tasks.TaskRecord
import net.prototux.dotlens.core.providers.tasks.TaskWrite
import kotlin.concurrent.Volatile

/**
 * The back-end as it is at each call. The mirror lasts as long as the connection, and when the user changes the CalDAV
 * login meanwhile the client it started with is closed. While [current] gives none, the last one answers (and says why
 * it cannot).
 */
internal class CurrentTasks(first: TaskBackend, private val current: suspend () -> TaskBackend?) : TaskBackend {
    @Volatile
    private var last = first

    override val name: String get() = last.name

    override suspend fun list(): ProviderResult<List<TaskRecord>> = now().list()
    override suspend fun add(title: String): TaskWrite = now().add(title)
    override suspend fun setDone(task: TaskRecord, done: Boolean): TaskWrite = now().setDone(task, done)
    override suspend fun rename(task: TaskRecord, title: String): TaskWrite = now().rename(task, title)
    override suspend fun delete(task: TaskRecord): TaskWrite = now().delete(task)

    private suspend fun now(): TaskBackend = (current() ?: last).also { last = it }
}
