package net.prototux.nothingeven.ui.shell

import androidx.compose.runtime.Composable
import net.prototux.nothingeven.ui.apps.AppsHubScreen
import net.prototux.nothingeven.ui.apps.conversate.ConversateSection
import net.prototux.nothingeven.ui.apps.navigate.NavigateSection
import net.prototux.nothingeven.ui.apps.notes.NotesSection
import net.prototux.nothingeven.ui.apps.quicklist.QuickListSection
import net.prototux.nothingeven.ui.apps.teleprompt.TelepromptSection
import net.prototux.nothingeven.ui.apps.terminal.TerminalSection
import net.prototux.nothingeven.ui.apps.transcribe.TranscribeSection
import net.prototux.nothingeven.ui.apps.translate.TranslateSection
import net.prototux.nothingeven.ui.common.ScreenColumn
import net.prototux.nothingeven.ui.console.ConsoleScreen
import net.prototux.nothingeven.ui.dashboard.DashboardScreen
import net.prototux.nothingeven.ui.devices.DevicesScreen
import net.prototux.nothingeven.ui.evenai.EvenAiScreen
import net.prototux.nothingeven.ui.firmware.FirmwareScreen
import net.prototux.nothingeven.ui.glasses.GlassesSettingsScreen
import net.prototux.nothingeven.ui.health.HealthScreen
import net.prototux.nothingeven.ui.home.HomeScreen
import net.prototux.nothingeven.ui.notifications.NotificationsScreen
import net.prototux.nothingeven.ui.plugins.PluginsScreen
import net.prototux.nothingeven.ui.providers.ProvidersScreen
import net.prototux.nothingeven.ui.settings.SettingsScreen

/** The screen of [route]. Screens with their own title use it; the P5 app sections get [Route.title]. */
@Composable
internal fun RouteContent(route: Route, models: ScreenModels, open: (Route) -> Unit) {
    val apps = models.apps
    when (route) {
        Route.Home -> HomeScreen(models.home, models.evenAi, open)
        Route.AppsHub -> AppsHubScreen(apps.hub, open)
        Route.GlassesHub -> DevicesScreen(models.devices, open, models.background)
        Route.SettingsHub -> SettingsScreen(models.settings, open, models.firstRun::restart)

        Route.EvenAi -> EvenAiScreen(models.evenAi)
        Route.Conversate -> AppColumn(route) { ConversateSection(apps.conversate) }
        Route.Translate -> AppColumn(route) { TranslateSection(apps.translate) }
        Route.Transcribe -> AppColumn(route) { TranscribeSection(apps.transcribe) }
        Route.Teleprompt -> AppColumn(route) { TelepromptSection(apps.teleprompt) }
        Route.Navigate -> AppColumn(route) { NavigateSection(apps.navigate) }
        Route.QuickList -> AppColumn(route) { QuickListSection(apps.quickList) }
        Route.Notes -> AppColumn(route) { NotesSection(apps.notes) }
        Route.Terminal -> AppColumn(route) { TerminalSection(apps.terminal) }
        Route.Dashboard -> DashboardScreen(models.dashboard)
        Route.Notifications -> NotificationsScreen(models.notifications)
        Route.Plugins -> PluginsScreen(models.plugins)

        Route.GlassesSettings -> GlassesSettingsScreen(models.glasses)
        Route.Health -> HealthScreen(models.health)
        Route.Firmware -> FirmwareScreen(models.firmware)

        Route.Providers -> ProvidersScreen(models.providers)
        Route.Console -> ConsoleScreen(models.console)
    }
}

@Composable
private fun AppColumn(route: Route, content: @Composable () -> Unit) = ScreenColumn(route.title) { content() }
