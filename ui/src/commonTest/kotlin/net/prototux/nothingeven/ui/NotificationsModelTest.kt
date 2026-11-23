package net.prototux.nothingeven.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.NotificationApp
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.live.toSettings
import net.prototux.nothingeven.ui.graph.live.withSettings
import net.prototux.nothingeven.ui.model.AppSettings
import net.prototux.nothingeven.ui.model.NotificationSettings
import net.prototux.nothingeven.ui.notifications.NotificationsModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationsModelTest {
    private val chat = NotificationApp("org.example.chat", "Chat", enabled = true)
    private val mail = NotificationApp("org.example.mail", "Mail", enabled = false)

    private fun graphWith(vararg apps: NotificationApp) = FakeGraph().apply {
        settings.settings.value = AppSettings(notifications = NotificationSettings(apps = apps.toList()))
    }

    @Test
    fun aToggleIsSavedThenTheWholeListIsSent() = runTest {
        val graph = graphWith(chat, mail)
        val model = NotificationsModel(graph, backgroundScope)
        model.setAllowed(mail.appId, true)
        settle()

        assertTrue(graph.settings.settings.value.notifications.apps.all { it.enabled })
        assertEquals(listOf(listOf(chat, mail.copy(enabled = true))), graph.devices.allowLists)
    }

    @Test
    fun forwardAllIsOffByDefaultAndOnSwitchesTheGlassesFilterOff() = runTest {
        // D57: an explicit switch, saved, the per-app list kept for when it goes off again.
        val graph = graphWith(chat, mail)
        val model = NotificationsModel(graph, backgroundScope)
        assertFalse(model.state.value.forwardAll)
        assertFalse(graph.settings.settings.value.notifications.forwards("org.example.other"))

        model.setForwardAll(true)
        settle()
        assertTrue(model.state.value.forwardAll)
        assertTrue(graph.settings.settings.value.notifications.forwards("org.example.other"))
        assertEquals(listOf("allowAllApps"), graph.devices.calls)
        assertEquals(listOf(chat, mail), graph.settings.settings.value.notifications.apps)

        model.setForwardAll(false)
        settle()
        assertEquals(listOf(listOf(chat, mail)), graph.devices.allowLists)
        assertFalse(graph.settings.settings.value.notifications.forwards(mail.appId), "mail is off in the list")
    }

    @Test
    fun forwardAllIsItsOwnConfigKey() {
        val config = net.prototux.nothingeven.core.data.config.AppConfig()
        assertFalse(config.notifications.forwardAll)
        val on = config.withSettings(AppSettings(notifications = NotificationSettings(forwardAll = true)))
        assertTrue(on.notifications.forwardAll)
        assertEquals(emptyList(), on.notifications.allowedApps)
        assertTrue(on.toSettings().notifications.forwardAll)
        assertTrue(net.prototux.nothingeven.core.data.config.ConfigToml.encode(on).contains("forward_all = true"))
    }

    @Test
    fun theMasterSwitchOffSendsEveryAppDisabled() = runTest {
        val graph = graphWith(chat)
        val model = NotificationsModel(graph, backgroundScope)
        model.setEnabled(false)
        settle()
        assertEquals(listOf(listOf(chat.copy(enabled = false))), graph.devices.allowLists)
        assertFalse(model.state.value.enabled)
    }

    @Test
    fun aBurstOfChangesEndsWithTheLatestListSent() = runTest {
        val graph = graphWith(chat, mail)
        graph.devices.portDelay = 2.seconds
        val model = NotificationsModel(graph, backgroundScope)
        model.setAllowed(chat.appId, false)
        runCurrent()
        model.setAllowed(mail.appId, true)
        model.removeApp(chat.appId)
        settle()

        assertTrue(graph.devices.allowLists.size <= 2, "sends were conflated: ${graph.devices.allowLists}")
        assertEquals(listOf(mail.copy(enabled = true)), graph.devices.allowLists.last())
    }

    @Test
    fun installedAppsAreListedOffUntilAllowed() = runTest {
        val graph = graphWith(chat)
        graph.installedApps.value = listOf(mail.copy(enabled = true), chat)
        val model = NotificationsModel(graph, backgroundScope)
        runCurrent()
        assertEquals(listOf(chat, mail), model.state.value.apps)

        model.setAllowed(mail.appId, true)
        settle()
        assertEquals(listOf(chat, mail.copy(enabled = true)), graph.settings.settings.value.notifications.apps)
    }

    @Test
    fun addingByIdNeedsAnId() = runTest {
        val graph = graphWith()
        val model = NotificationsModel(graph, backgroundScope)
        assertFalse(model.addApp("  ", "x"))
        assertTrue(model.addApp(" org.example.todo ", ""))
        settle()
        assertEquals(listOf(NotificationApp("org.example.todo", "org.example.todo", true)), graph.settings.settings.value.notifications.apps)
    }

    @Test
    fun aFailedSendIsShown() = runTest {
        val graph = graphWith(chat)
        graph.devices.result = PortResult.NotConnected
        val model = NotificationsModel(graph, backgroundScope)
        model.sendNow()
        settle()
        assertEquals(Outcome.Failed("Glasses not connected"), model.state.value.actions.last?.outcome)
    }
}
