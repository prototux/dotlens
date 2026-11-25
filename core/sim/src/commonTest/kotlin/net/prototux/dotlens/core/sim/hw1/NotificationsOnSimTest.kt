package net.prototux.nothingeven.core.sim.hw1

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.GlassesNotification
import net.prototux.nothingeven.core.device.NotificationApp
import net.prototux.nothingeven.core.device.NotificationDisplay
import net.prototux.nothingeven.core.device.NotificationPort
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.sim.DropReason
import net.prototux.nothingeven.core.sim.SimRecord
import net.prototux.nothingeven.core.sim.hw1.Hw1Rig.Companion.connected
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Hardware test 1: the test notification never showed although every file phase was acked. The firmware drops
 * notifications unless NOTIFICATION_CTRL turned them on and the app passes the whitelist (openCFW); the sim now
 * does the same (I113).
 */
class NotificationsOnSimTest {
    private fun note(app: String, id: Long = 1) =
        GlassesNotification(id, app, "App", "Test notification", "hello", Instant.fromEpochSeconds(1_700_000_000))

    private suspend fun Hw1Rig.send(app: String, id: Long = 1): PortResult {
        val r = assertNotNull(driver.port(NotificationPort)).notify(note(app, id))
        delay(2.seconds)
        return r
    }

    private fun Hw1Rig.shown(): Int = glasses.view.value.notifications.shown.size

    private suspend fun Hw1Rig.dropped(reason: DropReason): Int =
        world.env.log().count { it is SimRecord.Dropped && it.reason == reason }

    @Test
    fun theConnectTurnsNotificationsOnButAnUnlistedAppIsStillDropped() = runTest {
        val r = connected()
        assertEquals(true, r.glasses.view.value.notifications.enabled, "INIT sends NOTIFICATION_CTRL")
        assertEquals(true, r.glasses.view.value.notifications.autoDisplay)
        // What the hardware did: every phase acked, the port says Ok, nothing on the glasses.
        assertEquals(PortResult.Ok, r.send(NotificationPort.OWN_APP_ID))
        assertEquals(0, r.shown())
        assertEquals(1, r.dropped(DropReason.NotOnWhitelist))
    }

    @Test
    fun anAllowListAlwaysLetsTheTestNotificationThrough() = runTest {
        val r = connected()
        val port = assertNotNull(r.driver.port(NotificationPort))
        assertEquals(PortResult.Ok, port.setAllowed(listOf(NotificationApp("org.chat", "Chat", true))))
        assertEquals(PortResult.Ok, r.send(NotificationPort.OWN_APP_ID, 1))
        assertEquals(PortResult.Ok, r.send("org.chat", 2))
        assertEquals(PortResult.Ok, r.send("org.other", 3))
        val drops = r.world.env.log().filterIsInstance<SimRecord.Dropped>()
        assertEquals(2, r.shown(), "drops: $drops, files: ${r.glasses.view.value.files.mapValues { it.value.text() }}")
        assertEquals(1, r.dropped(DropReason.NotOnWhitelist))
    }

    @Test
    fun allAppsDisablesTheWhitelistAndAutoDisplayOffKeepsThemOffScreen() = runTest {
        val r = connected()
        val port = assertNotNull(r.driver.port(NotificationPort))
        assertEquals(PortResult.Ok, port.allowAllApps())
        assertEquals(PortResult.Ok, r.send("org.anything"))
        assertEquals(1, r.shown())
        assertEquals(PortResult.Ok, port.setDisplay(NotificationDisplay(autoDisplay = false)))
        assertEquals(false, r.glasses.view.value.notifications.autoDisplay)
        assertEquals(PortResult.Ok, r.send("org.anything", 2))
        assertEquals(1, r.shown(), "stored, no popup")
    }

    @Test
    fun withNotificationsOffTheGlassesDropEverything() = runTest {
        val r = connected()
        val port = assertNotNull(r.driver.port(NotificationPort))
        port.allowAllApps()
        // The state the glasses were in before this fix: nobody ever sent the control.
        r.glasses.firmware.update { it.copy(notifications = it.notifications.copy(enabled = null)) }
        assertEquals(PortResult.Ok, r.send("org.anything"))
        assertEquals(0, r.shown())
        assertTrue(r.dropped(DropReason.NotificationsOff) == 1)
    }
}
