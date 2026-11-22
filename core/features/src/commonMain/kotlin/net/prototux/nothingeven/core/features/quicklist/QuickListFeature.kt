package net.prototux.nothingeven.core.features.quicklist

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.nothingeven.core.device.PortKey
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.quicklist.QuickListPort
import net.prototux.nothingeven.core.device.quicklist.QuickListTick
import net.prototux.nothingeven.core.features.Feature
import net.prototux.nothingeven.core.features.FeatureContext
import net.prototux.nothingeven.core.features.conversate.ActionItem
import net.prototux.nothingeven.core.features.conversate.QuickListSink
import net.prototux.nothingeven.core.features.conversate.SinkResult
import net.prototux.nothingeven.core.features.evenai.tools.TaskItem
import net.prototux.nothingeven.core.features.evenai.tools.TaskList
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.settings.SettingsSchema
import net.prototux.nothingeven.core.providers.tasks.TaskBackend
import net.prototux.nothingeven.core.providers.tasks.TaskRecord
import net.prototux.nothingeven.core.providers.tasks.TaskWrite

/**
 * [backend] is the back-end `[quicklist]` names right now (built by the app graph from config.toml and the
 * SecretStore); null while it is not set up (a CalDAV URL missing, the tasks app not installed).
 */
class QuickListDeps(val backend: suspend () -> TaskBackend?)

/**
 * QuickList two-way (PLAN §4b, D30): the user's task back-end mirrored on the glasses' list. On each connect and
 * every `poll_s` the back-end is read and pushed when it changed; ticks on the glasses are written back; tasks
 * added through [addTitles], the [QuickListSink] of Conversate or [tasks] (Even AI tools) go to the back-end at
 * once, work without glasses, and reach the glasses while they are connected.
 */
class QuickListFeature(private val deps: QuickListDeps) : Feature, QuickListSink {
    override val id = ID
    override val requires: Set<PortKey<*>> = setOf(QuickListPort)
    override val settings: SettingsSchema = QuickListSettings.schema

    private val statusState = MutableStateFlow(QuickListStatus())
    val status: StateFlow<QuickListStatus> = statusState.asStateFlow()

    /** Something changed on the phone side: the running mirror reloads. */
    private val dirty = Channel<Unit>(Channel.CONFLATED)

    override suspend fun run(ctx: FeatureContext) {
        val port = ctx.port(QuickListPort) ?: return
        ctx.settings.map { QuickListSettings.from(it) }.distinctUntilChanged().collectLatest { s -> mirror(ctx, port, s) }
    }

    private suspend fun mirror(ctx: FeatureContext, port: QuickListPort, s: QuickListSettings): Unit = coroutineScope {
        val backend = deps.backend() ?: run {
            ctx.log("quicklist: no '${s.backend}' back-end set up; the glasses' list is left alone")
            statusState.update { it.copy(backend = null, problem = "the '${s.backend}' back-end is not set up") }
            awaitCancellation()
        }
        val ticks = Channel<QuickListTick>(Channel.UNLIMITED)
        // Subscribed before the first push, so no tick made right after it is missed.
        launch(start = CoroutineStart.UNDISPATCHED) { port.ticks.collect { ticks.send(it) } }
        val mirror = QuickListMirror(port, backend, s, statusState, ctx.log)
        dirty.tryReceive()
        mirror.reload()
        while (true) {
            val handled = withTimeoutOrNull(s.poll) {
                select {
                    ticks.onReceive { mirror.tick(it) }
                    dirty.onReceive { mirror.reload() }
                }
            }
            if (handled == null) mirror.reload()
        }
    }

    /** Conversate's action items; the owner goes in front of the text. [source] is not stored (no notes field in [TaskBackend]). */
    override suspend fun add(items: List<ActionItem>, source: String): SinkResult =
        when (val r = addTitles(items.map { i -> listOfNotNull(i.owner, i.text).joinToString(": ") })) {
            is ProviderResult.Ok -> SinkResult.Added(r.value)
            is ProviderResult.Failed -> SinkResult.Failed(r.error.message)
        }

    /** Adds each non-blank title; Ok with how many were added, Failed when none could be. */
    suspend fun addTitles(titles: List<String>): ProviderResult<Int> {
        val backend = deps.backend() ?: return ProviderResult.Failed(ProviderError.Source("no QuickList back-end is set up"))
        var added = 0
        val problems = mutableListOf<ProviderError>()
        for (title in titles.map { it.trim() }.filter { it.isNotEmpty() }) {
            when (val w = backend.add(title)) {
                is TaskWrite.Saved -> added++
                is TaskWrite.Failed -> problems += w.error
                is TaskWrite.Conflict -> problems += ProviderError.Source("'$title' was not added (conflict)")
            }
        }
        if (added > 0) dirty.trySend(Unit)
        return if (added == 0 && problems.isNotEmpty()) ProviderResult.Failed(problems.first()) else ProviderResult.Ok(added, problems)
    }

    /** The Even AI task tools: ids are the glasses' uids, so "tick 3" means the same task on both. */
    val tasks: TaskList = object : TaskList {
        override suspend fun tasks(): List<TaskItem> = current().map { (uid, t) -> TaskItem(uid.toLong(), t.title, t.done) }

        override suspend fun add(text: String): PortResult = when (val r = addTitles(listOf(text))) {
            is ProviderResult.Ok -> if (r.value > 0) PortResult.Ok else PortResult.Rejected(null, "nothing to add")
            is ProviderResult.Failed -> PortResult.Rejected(null, r.error.message)
        }

        override suspend fun setDone(id: Long, done: Boolean): PortResult {
            val backend = deps.backend() ?: return PortResult.Rejected(null, "no QuickList back-end is set up")
            val task = current().firstOrNull { it.first.toLong() == id }?.second ?: return PortResult.Rejected(null, "no such task")
            return when (val w = backend.setDone(task, done)) {
                is TaskWrite.Saved -> PortResult.Ok.also { dirty.trySend(Unit) }
                is TaskWrite.Conflict -> PortResult.Rejected(null, "the task changed meanwhile").also { dirty.trySend(Unit) }
                is TaskWrite.Failed -> PortResult.Rejected(null, w.error.message)
            }
        }

        private suspend fun current(): List<Pair<Int, TaskRecord>> {
            val backend = deps.backend() ?: return emptyList()
            val list = (backend.list() as? ProviderResult.Ok)?.value ?: statusState.value.tasks
            return UidMap.assign(list).toList()
        }
    }

    /** Re-read the back-end now (the UI's refresh); ignored while the glasses are not connected. */
    fun refreshNow() {
        dirty.trySend(Unit)
    }

    companion object {
        val ID = FeatureId("quick_list")
    }
}
