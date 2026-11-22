package net.prototux.nothingeven.platform.android.calendar

import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.prototux.nothingeven.core.providers.calendar.CalendarEvent
import net.prototux.nothingeven.core.providers.calendar.PhoneCalendarSource
import net.prototux.nothingeven.platform.android.permissions.Permission
import java.time.ZoneId
import kotlin.coroutines.CoroutineContext
import kotlin.time.Instant

/**
 * The phone's calendars through `CalendarContract.Instances`, which expands recurrences itself. Only calendars
 * the user shows in their calendar app, and no cancelled events. Without READ_CALENDAR it throws a
 * [SecurityException], which `PhoneCalendar` reports as a source failure; the UI asks for the permission when
 * the phone calendar is picked.
 */
class CalendarContractSource(
    context: Context,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val io: CoroutineContext = Dispatchers.IO,
) : PhoneCalendarSource {
    private val app = context.applicationContext

    override suspend fun events(from: Instant, until: Instant): List<CalendarEvent> = withContext(io) {
        if (app.checkSelfPermission(Permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            throw SecurityException("READ_CALENDAR not granted")
        }
        val window = queryWindow(from, until)
        val uri = Instances.CONTENT_URI.buildUpon()
            .also { ContentUris.appendId(it, window.first.toEpochMilliseconds()) }
            .also { ContentUris.appendId(it, window.second.toEpochMilliseconds()) }
            .build()
        val selection = "${Instances.VISIBLE} = 1 AND (${Instances.STATUS} IS NULL OR ${Instances.STATUS} != ${Events.STATUS_CANCELED})"
        val cursor = app.contentResolver.query(uri, PROJECTION, selection, null, "${Instances.BEGIN} ASC")
            ?: throw IllegalStateException("the calendar provider is not available")
        val rows = cursor.use { c -> buildList { while (c.moveToNext()) add(rowOf(c)) } }
        eventsOf(rows, from, until, zone())
    }

    private fun rowOf(c: Cursor) = InstanceRow(
        title = c.getString(0),
        beginMs = c.getLong(1),
        endMs = if (c.isNull(2)) null else c.getLong(2),
        location = c.getString(3),
        allDay = c.getInt(4) != 0,
    )

    private companion object {
        /** In [rowOf]'s column order. */
        val PROJECTION = arrayOf(Instances.TITLE, Instances.BEGIN, Instances.END, Instances.EVENT_LOCATION, Instances.ALL_DAY)
    }
}
