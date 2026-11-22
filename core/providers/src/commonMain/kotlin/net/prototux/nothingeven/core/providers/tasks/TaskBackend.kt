package net.prototux.nothingeven.core.providers.tasks

import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderResult
import kotlin.time.Instant

/**
 * One task of the user's list. [id] is the back-end's own key (a CalDAV href, a provider row id, a database id);
 * [version] what that back-end compares before a write (ETag, modification stamp), null when it has none.
 * [readOnly] tasks are shown but never written (a recurring CalDAV task, a read-only provider list).
 */
data class TaskRecord(
    val id: String,
    val title: String,
    val done: Boolean,
    val due: Instant? = null,
    val version: String? = null,
    val readOnly: Boolean = false,
)

/** The outcome of a write. On [Conflict] nothing was written and [current] is the stored copy (null: deleted). */
sealed interface TaskWrite {
    data class Saved(val task: TaskRecord) : TaskWrite
    data class Conflict(val current: TaskRecord?) : TaskWrite
    data class Failed(val error: ProviderError) : TaskWrite
}

/**
 * Where QuickList tasks live (decision D30): CalDAV VTODO, the Android tasks provider (OpenTasks / Tasks.org), or
 * this app's database. Writes name the copy they change ([TaskRecord.version]): a back-end that sees a newer one
 * returns [TaskWrite.Conflict], and the caller keeps the stored copy (server wins).
 */
interface TaskBackend {
    /** For logs and the UI: "CalDAV cloud.example", "Tasks.org", "this device". */
    val name: String

    suspend fun list(): ProviderResult<List<TaskRecord>>

    suspend fun add(title: String): TaskWrite

    suspend fun setDone(task: TaskRecord, done: Boolean): TaskWrite

    suspend fun rename(task: TaskRecord, title: String): TaskWrite

    suspend fun delete(task: TaskRecord): TaskWrite
}

/** A refusal for a [TaskRecord.readOnly] task, the same message for every back-end. */
fun readOnlyFailure(task: TaskRecord): TaskWrite.Failed =
    TaskWrite.Failed(ProviderError.Source("'${task.title}' is read-only here; change it in your tasks app"))
