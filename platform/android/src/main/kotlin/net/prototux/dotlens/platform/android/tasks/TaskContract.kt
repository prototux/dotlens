package net.prototux.nothingeven.platform.android.tasks

import net.prototux.nothingeven.core.providers.tasks.TaskRecord
import kotlin.time.Instant

/** One Android tasks provider's contract: where tasks and lists are, and how a row reads and is written. */
internal sealed interface TaskContract {
    val label: String
    val authority: String
    val readPermission: String
    val writePermission: String
    val tasksUri: String
    val listsUri: String
    val taskColumns: List<String>
    val listColumns: List<String>

    fun taskUri(id: Long): String = "$tasksUri/$id"

    /** Selection over the tasks of [listId]; null with [queryUri] doing the filtering. */
    fun selection(listId: Long): Pair<String?, List<String>>

    fun queryUri(listId: Long): String = tasksUri

    /** Null for rows the QuickList leaves out (cancelled, an instance of a recurring task). */
    fun record(row: Map<String, Any?>): TaskRecord?

    fun insertValues(title: String, listId: Long): Map<String, Any?>

    fun doneValues(done: Boolean, now: Instant): Map<String, Any?>

    fun titleValues(title: String): Map<String, Any?> = mapOf("title" to title)

    /** Lists a non-sync-adapter app may write to, in the provider's order: (id, name). */
    fun writableLists(rows: List<Map<String, Any?>>): List<Pair<Long, String>>

    /**
     * OpenTasks' `TaskContract` (dmfs/opentasks, `opentasks-contract`), the store DAVx5 syncs to CalDAV. Status 0
     * needs action, 2 completed, 3 cancelled; `completed` and `last_modified` are epoch ms. [TaskRecord.version] is
     * `last_modified`. That apps other than sync adapters may insert into a synced list is unverified on a phone.
     */
    data object OpenTasks : TaskContract {
        override val label = "OpenTasks"
        override val authority = "org.dmfs.tasks"
        override val readPermission = "org.dmfs.permission.READ_TASKS"
        override val writePermission = "org.dmfs.permission.WRITE_TASKS"
        override val tasksUri = "content://$authority/tasks"
        override val listsUri = "content://$authority/tasklists"
        override val taskColumns = listOf("_id", "title", "status", "due", "last_modified", "rrule", "original_instance_id")
        override val listColumns = listOf("_id", "list_name", "visible", "sync_enabled")

        override fun selection(listId: Long) = "list_id = ? AND status != ?" to listOf(listId.toString(), STATUS_CANCELLED.toString())

        override fun record(row: Map<String, Any?>): TaskRecord? {
            val id = row.long("_id") ?: return null
            if (row.long("status") == STATUS_CANCELLED.toLong()) return null
            return TaskRecord(
                id = id.toString(),
                title = row.string("title").orEmpty(),
                done = row.long("status") == STATUS_COMPLETED.toLong(),
                due = row.long("due")?.let(Instant::fromEpochMilliseconds),
                version = row.long("last_modified")?.toString(),
                readOnly = row.string("rrule") != null || row.long("original_instance_id") != null,
            )
        }

        override fun insertValues(title: String, listId: Long) = mapOf("title" to title, "list_id" to listId, "status" to STATUS_NEEDS_ACTION)

        override fun doneValues(done: Boolean, now: Instant): Map<String, Any?> =
            if (done) mapOf("status" to STATUS_COMPLETED, "completed" to now.toEpochMilliseconds()) else mapOf("status" to STATUS_NEEDS_ACTION, "completed" to null)

        override fun writableLists(rows: List<Map<String, Any?>>) = rows
            .filter { it.long("visible") != 0L && it.long("sync_enabled") != 0L }
            .mapNotNull { r -> r.long("_id")?.let { it to r.string("list_name").orEmpty() } }

        private const val STATUS_NEEDS_ACTION = 0
        private const val STATUS_COMPLETED = 2
        private const val STATUS_CANCELLED = 3
    }

    /**
     * Tasks.org's API v0 (`tasks/tasks` CONTENT_PROVIDER.md): filtering by URI query parameters, `completed_at` 0
     * for open tasks, `modified_at` (epoch ms) as [TaskRecord.version], `is_read_only` rows and `read_only` lists
     * refused. Completing a recurring task advances the series there, so recurring tasks stay writable.
     */
    data object TasksOrg : TaskContract {
        override val label = "Tasks.org"
        override val authority = "org.tasks.api"
        override val readPermission = "org.tasks.permission.READ_TASKS"
        override val writePermission = "org.tasks.permission.WRITE_TASKS"
        override val tasksUri = "content://$authority/v0/tasks"
        override val listsUri = "content://$authority/v0/lists"
        override val taskColumns = listOf("_id", "title", "completed_at", "due_date", "modified_at", "is_read_only", "parent_id")
        override val listColumns = listOf("_id", "title", "access")

        /** The API's default page is 100 rows. */
        private const val LIMIT = 500

        override fun selection(listId: Long): Pair<String?, List<String>> = null to emptyList()

        override fun queryUri(listId: Long) = "$tasksUri?list_id=$listId&parent_id=0&limit=$LIMIT"

        override fun record(row: Map<String, Any?>): TaskRecord? {
            val id = row.long("_id") ?: return null
            return TaskRecord(
                id = id.toString(),
                title = row.string("title").orEmpty(),
                done = (row.long("completed_at") ?: 0L) != 0L,
                due = row.long("due_date")?.takeIf { it != 0L }?.let(Instant::fromEpochMilliseconds),
                version = row.long("modified_at")?.toString(),
                readOnly = row.long("is_read_only") == 1L,
            )
        }

        override fun insertValues(title: String, listId: Long) = mapOf("title" to title, "list_id" to listId)

        override fun doneValues(done: Boolean, now: Instant) = mapOf("completed_at" to if (done) now.toEpochMilliseconds() else 0L)

        override fun writableLists(rows: List<Map<String, Any?>>) = rows
            .filter { it.string("access") != "read_only" }
            .mapNotNull { r -> r.long("_id")?.let { it to r.string("title").orEmpty() } }
    }

    companion object {
        /**
         * `auto` tries OpenTasks first, as DAVx5's default store (research `notes_tasks.md` §5). A getter: the
         * companion can be initialised while one of the objects still is, which left a null in a stored list.
         */
        val ALL: List<TaskContract> get() = listOf(OpenTasks, TasksOrg)

        fun of(configName: String): List<TaskContract> = when (configName) {
            "opentasks" -> listOf(OpenTasks)
            "tasks_org" -> listOf(TasksOrg)
            else -> ALL
        }
    }
}
