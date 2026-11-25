package net.prototux.nothingeven.platform.android.permissions

import kotlin.test.Test
import kotlin.test.assertEquals

class PermissionsTest {
    @Test
    fun notificationsNeedARuntimeGrantFromApi33() {
        val ble = listOf(Permission.BLUETOOTH_SCAN, Permission.BLUETOOTH_CONNECT)
        assertEquals(ble, runtimePermissions(31))
        assertEquals(ble, runtimePermissions(32))
        assertEquals(ble + Permission.POST_NOTIFICATIONS, runtimePermissions(33))
    }

    @Test
    fun theCalendarIsAskedOnlyOnceThePhoneCalendarIsChosen() {
        assertEquals(emptyList(), featurePermissions(phoneCalendar = false))
        assertEquals(listOf(Permission.READ_CALENDAR), featurePermissions(phoneCalendar = true))
    }
}
