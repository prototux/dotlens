package net.prototux.nothingeven.platform.android.tasks

import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.tasks.TaskWrite
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

/** The provider back-end's logic on the JVM, over a fake of the content-provider calls. */
class ProviderTasksTest {
    private val clock = object : Clock {
        override fun now() = Instant.fromEpochMilliseconds(5_000)
    }

    /** One table per uri prefix; rows by id. Mimics OpenTasks: an update bumps last_modified. */
    private class FakeRows(private val stamp: String) : TaskRows {
        val tasks = linkedMapOf<Long, MutableMap<String, Any?>>()
        val lists = mutableListOf<Map<String, Any?>>()
        val updates = mutableListOf<Pair<String, Map<String, Any?>>>()
        var installed = setOf("org.dmfs.tasks")
        private var nextId = 1L

        override fun installed(authority: String) = authority in installed

        override fun query(uri: String, columns: List<String>, selection: String?, args: List<String>): List<Map<String, Any?>> = when {
            uri.contains("lists") -> lists
            uri.substringBefore('?').substringAfterLast('/').toLongOrNull() != null -> listOfNotNull(tasks[uri.substringAfterLast('/').toLong()])
            else -> tasks.values.filter { args.isEmpty() || it["list_id"].toString() == args[0] }.filter { it["status"] != 3 }.toList()
        }

        override fun insert(uri: String, values: Map<String, Any?>): Long = nextId++.also { tasks[it] = (values + ("_id" to it) + (stamp to 1L)).toMutableMap() }

        override fun update(uri: String, values: Map<String, Any?>): Int {
            updates += uri to values
            val row = tasks[uri.substringAfterLast('/').toLong()] ?: return 0
            row.putAll(values)
            row[stamp] = (row[stamp] as Long) + 1
            return 1
        }

        override fun delete(uri: String): Int = if (tasks.remove(uri.substringAfterLast('/').toLong()) != null) 1 else 0
    }

    private fun openTasks(rows: FakeRows) = ProviderTasks(rows, TaskContract.OpenTasks, listId = null, clock, EmptyCoroutineContext)

    @Test
    fun openTasksRowsMapToTasksAndTheFirstSyncedListIsUsed() = runTest {
        val rows = FakeRows("last_modified")
        rows.lists += mapOf("_id" to "7", "list_name" to "Local, hidden", "visible" to "0", "sync_enabled" to "1")
        rows.lists += mapOf("_id" to "9", "list_name" to "Nextcloud", "visible" to "1", "sync_enabled" to "1")
        val b = openTasks(rows)
        val added = assertIs<TaskWrite.Saved>(b.add("Milk")).task
        assertEquals(9L, rows.tasks.getValue(added.id.toLong())["list_id"])
        rows.tasks[50] = mutableMapOf("_id" to 50L, "title" to "Weekly", "status" to 0, "list_id" to 9L, "rrule" to "FREQ=WEEKLY", "last_modified" to 1L)
        rows.tasks[51] = mutableMapOf("_id" to 51L, "title" to "Dropped", "status" to 3, "list_id" to 9L, "last_modified" to 1L)
        val all = (b.list() as ProviderResult.Ok).value
        assertEquals(listOf("Milk", "Weekly"), all.map { it.title })
        assertTrue(all[1].readOnly)
    }

    @Test
    fun aTickWritesStatusAndCompletedAndAStaleCopyIsAConflict() = runTest {
        val rows = FakeRows("last_modified")
        rows.lists += mapOf("_id" to 9L, "list_name" to "L", "visible" to 1L, "sync_enabled" to 1L)
        val b = openTasks(rows)
        val milk = assertIs<TaskWrite.Saved>(b.add("Milk")).task
        val done = assertIs<TaskWrite.Saved>(b.setDone(milk, true)).task
        assertTrue(done.done)
        assertEquals(mapOf<String, Any?>("status" to 2, "completed" to 5_000L), rows.updates.single().second)

        // milk is the copy before the tick: its last_modified is old now.
        assertIs<TaskWrite.Conflict>(b.rename(milk, "Oat milk"))
        assertEquals(1, rows.updates.size)
    }

    @Test
    fun tasksOrgCompletesWithCompletedAtAndHonoursReadOnlyRows() = runTest {
        val rows = FakeRows("modified_at")
        rows.installed = setOf("org.tasks.api")
        rows.lists += mapOf("_id" to 3L, "title" to "Shared", "access" to "read_only")
        rows.lists += mapOf("_id" to 4L, "title" to "Mine", "access" to "owner")
        val b = ProviderTasks(rows, TaskContract.TasksOrg, listId = null, clock, EmptyCoroutineContext)
        val t = assertIs<TaskWrite.Saved>(b.add("Bread")).task
        assertEquals(4L, rows.tasks.getValue(t.id.toLong())["list_id"])
        assertIs<TaskWrite.Saved>(b.setDone(t, true))
        assertEquals(mapOf<String, Any?>("completed_at" to 5_000L), rows.updates.single().second)
        assertEquals("content://org.tasks.api/v0/tasks?list_id=4&parent_id=0&limit=500", TaskContract.TasksOrg.queryUri(4))

        rows.tasks[60] = mutableMapOf("_id" to 60L, "title" to "Theirs", "is_read_only" to 1L, "modified_at" to 1L)
        val theirs = TaskContract.TasksOrg.record(rows.tasks.getValue(60))!!
        assertIs<TaskWrite.Failed>(b.setDone(theirs, true))
    }

    @Test
    fun autoPicksOpenTasksBeforeTasksOrg() {
        assertEquals(listOf(TaskContract.OpenTasks, TaskContract.TasksOrg), TaskContract.of("auto"))
        assertEquals(listOf(TaskContract.TasksOrg), TaskContract.of("tasks_org"))
    }

    @Test
    fun aMissingPermissionIsReportedAsSuch() = runTest {
        val rows = object : TaskRows by FakeRows("last_modified") {
            override fun query(uri: String, columns: List<String>, selection: String?, args: List<String>): List<Map<String, Any?>> =
                throw SecurityException("no")
        }
        val r = ProviderTasks(rows, TaskContract.OpenTasks, listId = 1, clock, EmptyCoroutineContext).list()
        assertTrue("permission" in (r as ProviderResult.Failed).error.message)
    }
}
