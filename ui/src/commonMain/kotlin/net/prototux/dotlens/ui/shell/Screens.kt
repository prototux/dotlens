package net.prototux.nothingeven.ui.shell

import kotlinx.coroutines.CoroutineScope
import net.prototux.nothingeven.ui.apps.AppsModels
import net.prototux.nothingeven.ui.console.ConsoleModel
import net.prototux.nothingeven.ui.dashboard.DashboardModel
import net.prototux.nothingeven.ui.devices.BackgroundModel
import net.prototux.nothingeven.ui.devices.DevicesModel
import net.prototux.nothingeven.ui.evenai.EvenAiModel
import net.prototux.nothingeven.ui.firmware.FirmwareModel
import net.prototux.nothingeven.ui.glasses.GlassesSettingsModel
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.health.HealthModel
import net.prototux.nothingeven.ui.home.HomeModel
import net.prototux.nothingeven.ui.notifications.NotificationsModel
import net.prototux.nothingeven.ui.onboarding.FirstRunModel
import net.prototux.nothingeven.ui.plugins.PluginsModel
import net.prototux.nothingeven.ui.providers.ProvidersModel
import net.prototux.nothingeven.ui.settings.SettingsModel

/** One state holder per screen, alive as long as the app UI, so switching screens keeps their state. */
class ScreenModels(graph: AppGraph, scope: CoroutineScope) {
    val firstRun = FirstRunModel(graph, scope)
    val home = HomeModel(graph, scope)
    val devices = DevicesModel(graph, scope)

    /** D50; null where the platform has nothing to allow (desktop). */
    val background = graph.background?.let { BackgroundModel(it, scope) }
    val glasses = GlassesSettingsModel(graph, scope)
    val health = HealthModel(graph, scope)
    val firmware = FirmwareModel(graph, scope)
    val evenAi = EvenAiModel(graph, scope)
    val apps = AppsModels(graph, scope)
    val dashboard = DashboardModel(graph, scope)
    val notifications = NotificationsModel(graph, scope)
    val plugins = PluginsModel(graph.plugins, scope)
    val providers = ProvidersModel(graph, scope)
    val settings = SettingsModel(graph, scope)
    val console = ConsoleModel(graph, scope)
}
