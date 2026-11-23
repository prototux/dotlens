package net.prototux.nothingeven.core.features

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.NotificationApp
import net.prototux.nothingeven.core.device.NotificationDisplay
import net.prototux.nothingeven.core.device.NotificationPort
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.features.notifications.NotificationsFeature
import net.prototux.nothingeven.core.providers.settings.SettingValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

class NotificationsFeatureTest {
    private val port = FakeNotifications()
    private val feature = NotificationsFeature()

    private fun TestScope.started(vararg extra: Pair<String, SettingValue>): Harness {
        val h = Harness(this, mapOf(NotificationPort to port), feature)
        h.config[NotificationsFeature.ID] = mapOf(
            "enabled" to SettingValue.Flag(true),
            "apps" to SettingValue.Pairs(listOf("chat.app" to "Chat", "mail.app" to "Mail")),
        ) + extra
        h.start()
        h.ready()
        return h
    }

    private fun Harness.post(scope: TestScope, vararg ns: Pair<String, Long>) {
        ns.forEach { (app, id) -> check(notifications.tryEmit(notification(app, id))) }
        scope.testScheduler.runCurrent()
    }

    @Test
    fun offByDefault() = runTest {
        val h = Harness(this, mapOf(NotificationPort to port), feature)
        h.start()
        h.ready()
        h.post(this, "chat.app" to 1L)
        assertEquals(emptyList(), port.shown)
        assertEquals(emptyList(), port.allowLists)
    }

    @Test
    fun theDisplaySettingsGoToTheGlassesAtStartAndOnEveryChange() = runTest {
        val h = started()
        assertEquals(listOf(NotificationDisplay()), port.displays)
        h.config[NotificationsFeature.ID] = mapOf(
            "enabled" to SettingValue.Flag(true),
            "apps" to SettingValue.Pairs(listOf("chat.app" to "Chat", "mail.app" to "Mail")),
            "display_seconds" to SettingValue.Integer(8),
            "do_not_disturb" to SettingValue.Flag(true),
        )
        testScheduler.runCurrent()
        assertEquals(NotificationDisplay(autoDisplay = true, displaySeconds = 8, doNotDisturb = true), port.displays.last())
        assertEquals(1, port.allowLists.size, "an unchanged allow list is not pushed again")
    }

    @Test
    fun onlyAllowedAppsAreForwardedAndTheAllowListGoesToTheGlasses() = runTest {
        val h = started()
        assertEquals(listOf(listOf(NotificationApp("chat.app", "Chat", true), NotificationApp("mail.app", "Mail", true))), port.allowLists)

        h.post(this, "chat.app" to 1L, "bank.app" to 2L, "mail.app" to 3L)
        assertEquals(listOf("chat.app", "mail.app"), port.shown.map { it.appId })
        assertEquals(1, feature.stats.value.filtered)

        h.config[NotificationsFeature.ID] = mapOf(
            "enabled" to SettingValue.Flag(true),
            "apps" to SettingValue.Pairs(listOf("bank.app" to "Bank")),
        )
        testScheduler.runCurrent()
        assertEquals(listOf(NotificationApp("bank.app", "Bank", true)), port.allowLists.last())
        h.post(this, "bank.app" to 4L)
        assertEquals("bank.app", port.shown.last().appId)
    }

    @Test
    fun anEmptyAllowListForwardsNothing() = runTest {
        // D57: the empty list never meant "every app".
        val h = started("apps" to SettingValue.Pairs(emptyList()))
        h.post(this, "chat.app" to 1L)
        assertEquals(emptyList(), port.shown)
        assertEquals(listOf(emptyList()), port.allowLists)
        assertEquals(0, port.allowAll)
    }

    @Test
    fun forwardAllAppsSwitchesTheGlassesFilterOffAndBackToTheList() = runTest {
        val h = started("forward_all" to SettingValue.Flag(true))
        assertEquals(1, port.allowAll)
        assertEquals(emptyList(), port.allowLists, "no allow list while every app goes")
        h.post(this, "bank.app" to 1L, "chat.app" to 2L)
        assertEquals(listOf("bank.app", "chat.app"), port.shown.map { it.appId })

        h.config[NotificationsFeature.ID] = mapOf(
            "enabled" to SettingValue.Flag(true),
            "apps" to SettingValue.Pairs(listOf("chat.app" to "Chat")),
            "forward_all" to SettingValue.Flag(false),
        )
        testScheduler.runCurrent()
        assertEquals(listOf(listOf(NotificationApp("chat.app", "Chat", true))), port.allowLists)
        h.post(this, "bank.app" to 3L)
        assertEquals(2, port.shown.size, "the list applies again")
    }

    @Test
    fun aBurstIsPacedToTheWindow() = runTest {
        val h = started()
        h.post(this, *(1L..5L).map { "chat.app" to it }.toTypedArray())
        assertEquals(listOf(1L, 2L, 3L), port.shown.map { it.id })

        testScheduler.advanceTimeBy(9.seconds)
        assertEquals(3, port.shown.size)
        testScheduler.advanceTimeBy(2.seconds)
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), port.shown.map { it.id })
    }

    @Test
    fun waitingUpdatesCoalesceAndAFullQueueDropsTheOldest() = runTest {
        val h = started("burst" to SettingValue.Integer(1), "queue_max" to SettingValue.Integer(2))
        h.post(this, "chat.app" to 1L)
        assertEquals(listOf(1L), port.shown.map { it.id })

        check(h.notifications.tryEmit(notification("chat.app", 2)))
        check(h.notifications.tryEmit(notification("chat.app", 3, title = "old")))
        check(h.notifications.tryEmit(notification("chat.app", 3, title = "new")))
        check(h.notifications.tryEmit(notification("mail.app", 4)))
        testScheduler.runCurrent()

        testScheduler.advanceTimeBy(25.seconds)
        assertEquals(listOf(1L, 3L, 4L), port.shown.map { it.id })
        assertEquals("new", port.shown[1].title)
        assertEquals(1, feature.stats.value.coalesced)
        assertEquals(1, feature.stats.value.dropped)
    }

    @Test
    fun aFailedNotificationIsCounted() = runTest {
        port.answer = PortResult.NotConnected
        val h = started()
        h.post(this, "chat.app" to 1L)
        assertEquals(1, feature.stats.value.failed)
        assertEquals(PortResult.NotConnected, feature.stats.value.lastFailure)
    }
}
