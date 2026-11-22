package net.prototux.nothingeven.core.features.quicklist

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.quicklist.QuickListEntry
import net.prototux.nothingeven.core.device.quicklist.QuickListPort
import net.prototux.nothingeven.core.device.quicklist.QuickListTick
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.tasks.TaskBackend
import net.prototux.nothingeven.core.providers.tasks.TaskRecord
import net.prototux.nothingeven.core.providers.tasks.TaskWrite

/**
 * Keeps the glasses' QuickList equal to [backend] while connected: [reload] reads the back-end and pushes when
 * the rows differ; [tick] writes a tick made on the glasses. A tick the back-end refuses or that hits a
 * conflict is not kept: the stored copy wins (D30), is logged, and goes back to the glasses.
 */
internal class QuickListMirror(
    private val port: QuickListPort,
    private val backend: TaskBackend,
    private val settings: QuickListSettings,
    private val status: MutableStateFlow<QuickListStatus>,
    private val log: (String) -> Unit,
) {
    private var byUid: Map<Int, TaskRecord> = emptyMap()
    private var shown: List<QuickListEntry>? = null

    suspend fun reload() {
        when (val r = backend.list()) {
            is ProviderResult.Failed -> {
                log("quicklist: ${backend.name}: ${r.error.message}")
                status.update { it.copy(problem = r.error.message) }
            }
            is ProviderResult.Ok -> {
                byUid = UidMap.assign(r.value)
                status.update { it.copy(backend = backend.name, tasks = r.value, problem = null) }
                push(rows())
            }
        }
    }

    suspend fun tick(t: QuickListTick) {
        val task = byUid[t.uid] ?: return log("quicklist: tick for a task no longer listed (uid ${t.uid})")
        when (val w = backend.setDone(task, t.done)) {
            is TaskWrite.Saved -> {
                byUid = byUid + (t.uid to w.task)
                shown = shown?.map { if (it.uid == t.uid) it.copy(done = t.done) else it }
                status.update { s -> s.copy(tasks = s.tasks.map { if (it.id == w.task.id) w.task else it }) }
            }
            is TaskWrite.Conflict -> {
                log("quicklist: '${task.title}' changed in ${backend.name} meanwhile; its copy wins, the tick is dropped")
                revert()
            }
            is TaskWrite.Failed -> {
                log("quicklist: tick of '${task.title}' not saved: ${w.error.message}")
                status.update { it.copy(problem = w.error.message) }
                revert()
            }
        }
    }

    /** The glasses show the tick already: push again from the back-end. */
    private suspend fun revert() {
        shown = null
        reload()
    }

    /** Open tasks first in back-end order, then ticked ones when wanted, cut to the device's capacity. */
    private fun rows(): List<QuickListEntry> {
        val entries = byUid.entries.map { (uid, t) -> t to QuickListEntry(uid, t.title, t.done, t.due) }
        val order = status.value.tasks.withIndex().associate { it.value.id to it.index }
        val sorted = entries.sortedBy { order[it.first.id] ?: Int.MAX_VALUE }.map { it.second }
        val open = sorted.filterNot { it.done }
        val done = if (settings.showDone) sorted.filter { it.done } else emptyList()
        return (open + done).take(port.capacity)
    }

    private suspend fun push(rows: List<QuickListEntry>) {
        if (rows == shown) return
        when (val r = port.show(rows)) {
            PortResult.Ok -> shown = rows
            else -> log("quicklist: push of ${rows.size} task(s): $r")
        }
    }
}

/** What the UI shows of the QuickList: the back-end's tasks and the last problem, if any. */
data class QuickListStatus(val backend: String? = null, val tasks: List<TaskRecord> = emptyList(), val problem: String? = null)
