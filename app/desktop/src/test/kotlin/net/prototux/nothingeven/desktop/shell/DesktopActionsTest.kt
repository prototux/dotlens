package net.prototux.nothingeven.desktop.shell

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.desktop.DesktopConfigTransfer
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.SettingsStore
import net.prototux.nothingeven.ui.model.AppSettings
import net.prototux.nothingeven.ui.model.ThemeId

class DesktopActionsTest {
    private class FakeSettings : SettingsStore {
        val state = MutableStateFlow(AppSettings())
        var exportResult: Outcome = Outcome.Ok("Saved to /tmp/x.zip")
        var refuse = false
        override val settings: StateFlow<AppSettings> = state

        override suspend fun update(transform: (AppSettings) -> AppSettings): Outcome {
            if (refuse) return Outcome.Failed("Not saved: disk full")
            state.value = transform(state.value)
            return Outcome.Ok()
        }

        override suspend fun export() = exportResult
        override suspend fun import(): Outcome = DesktopConfigTransfer.CANCELLED
    }

    private class FakeDevices : DeviceControl {
        override val running = MutableStateFlow(true)
        override suspend fun connect() = Outcome.Ok().also { running.value = true }
        override suspend fun disconnect() = Outcome.Ok("Disconnected").also { running.value = false }
        override suspend fun sendTestNotification(): Outcome = Outcome.Failed("Glasses not connected")
        override suspend fun refreshDashboard(): Outcome = Outcome.Ok()
    }

    private val settings = FakeSettings()
    private val devices = FakeDevices()

    private fun TestScope.actions() = DesktopActions(settings, devices, { Outcome.Ok("Saved") }, backgroundScope)

    @Test
    fun aThemeSwitchIsSavedQuietlyAndReportedOnlyWhenItFails() = runTest {
        val a = actions()
        a.setTheme(ThemeId.Nothing)
        runCurrent()
        assertEquals(ThemeId.Nothing, settings.state.value.theme)
        assertNull(a.notice.value)

        settings.refuse = true
        a.setTheme(ThemeId.Even)
        runCurrent()
        assertEquals("Not saved: disk full", (a.notice.value!!.outcome as Outcome.Failed).detail)
        a.dismiss()
        runCurrent()
        assertNull(a.notice.value)
    }

    @Test
    fun fileActionsAlwaysSayWhereTheFileWentButACancelSaysNothing() = runTest {
        val a = actions()
        a.exportConfig()
        runCurrent()
        assertEquals(DesktopActions.EXPORT, a.notice.value?.action)
        a.importConfig()
        runCurrent()
        assertNull(a.notice.value)
    }

    @Test
    fun trayActionsDriveTheSession() = runTest {
        val a = actions()
        a.disconnect()
        runCurrent()
        assertEquals(false, a.linkRunning.value)
        assertNull(a.notice.value)
        a.sendTestNotification()
        runCurrent()
        assertEquals(DesktopActions.TEST_NOTIFICATION, a.notice.value?.action)
    }
}
