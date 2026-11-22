package net.prototux.nothingeven.core.providers.tasks

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import kotlinx.datetime.TimeZone
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.ConnectionTest
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.map
import net.prototux.nothingeven.core.providers.tasks.caldav.DavClient
import net.prototux.nothingeven.core.providers.tasks.caldav.DavConfig
import net.prototux.nothingeven.core.providers.tasks.caldav.DavEdit
import net.prototux.nothingeven.core.providers.tasks.caldav.DavObjects
import net.prototux.nothingeven.core.providers.tasks.caldav.DavResource
import net.prototux.nothingeven.core.providers.tasks.caldav.ICalText
import kotlin.time.Clock

/**
 * QuickList tasks as VTODOs in one CalDAV collection (D30, RFC 5545 §3.6.2). [TaskRecord.id] is the href,
 * [TaskRecord.version] the ETag. Cancelled tasks are left out; a recurring task (RRULE) is read-only (no tick,
 * rename or delete), since ticking it properly means advancing the series and deleting it drops every occurrence. A write against a changed ETag is a conflict: the server's copy
 * wins and nothing is written (D30).
 */
class CalDavTasks internal constructor(
    cfg: DavConfig,
    private val http: HttpClient,
    private val zone: () -> TimeZone = { TimeZone.currentSystemDefault() },
    private val clock: Clock = Clock.System,
) : TaskBackend, ConnectionTest, AutoCloseable {
    private val dav = DavClient(cfg, http)
    private val objects = DavObjects(dav, VTODO, clock, ::record)

    override val name: String = "CalDAV ${dav.host}"

    override fun close() = http.close()

    override suspend fun testConnection(): ProviderResult<String> = dav.check(VTODO).map { "${dav.host}: task list '$it'" }

    override suspend fun list(): ProviderResult<List<TaskRecord>> = dav.report(VTODO).map { found -> found.mapNotNull(::record) }

    override suspend fun add(title: String): TaskWrite =
        objects.create(listOf("SUMMARY:${ICalText.escape(title)}", "STATUS:NEEDS-ACTION")).toTaskWrite()

    override suspend fun setDone(task: TaskRecord, done: Boolean): TaskWrite {
        if (task.readOnly) return readOnlyFailure(task)
        return objects.edit(task.id, task.version) { ics ->
            if (done) {
                ics.set("STATUS", "COMPLETED")
                ics.set("COMPLETED", ICalText.utc(clock.now()))
                ics.set("PERCENT-COMPLETE", "100")
            } else {
                ics.set("STATUS", "NEEDS-ACTION")
                ics.remove("COMPLETED")
                ics.remove("PERCENT-COMPLETE")
            }
        }.toTaskWrite()
    }

    override suspend fun rename(task: TaskRecord, title: String): TaskWrite {
        if (task.readOnly) return readOnlyFailure(task)
        return objects.edit(task.id, task.version) { it.setText("SUMMARY", title) }.toTaskWrite()
    }

    override suspend fun delete(task: TaskRecord): TaskWrite {
        if (task.readOnly) return readOnlyFailure(task)
        return objects.delete(task.id, task.version, task).toTaskWrite()
    }

    private fun record(r: DavResource): TaskRecord? {
        val ics = ICalText.parse(r.data, VTODO)
        if (!ics.valid) return null
        val status = ics.raw("STATUS")?.uppercase()
        if (status == "CANCELLED") return null
        return TaskRecord(
            id = r.href,
            title = ics.text("SUMMARY").orEmpty(),
            done = status == "COMPLETED" || ics.has("COMPLETED"),
            due = ics.instant("DUE", zone()),
            version = r.etag,
            readOnly = ics.has("RRULE"),
        )
    }

    private fun DavEdit<TaskRecord>.toTaskWrite(): TaskWrite = when (this) {
        is DavEdit.Saved -> TaskWrite.Saved(record)
        is DavEdit.Conflict -> TaskWrite.Conflict(current)
        is DavEdit.Failed -> TaskWrite.Failed(error)
    }

    companion object {
        const val VTODO = "VTODO"

        /** Clients are opened for the QuickList feature (its id, as the UI and `[features] disabled` name it). */
        val FEATURE = FeatureId("quick_list")

        fun create(cfg: DavConfig, http: HttpFactory, zone: () -> TimeZone = { TimeZone.currentSystemDefault() }): CalDavTasks =
            CalDavTasks(cfg, http.client(FEATURE) { install(HttpTimeout) }, zone)
    }
}
