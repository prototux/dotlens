package net.prototux.dotlens.ui.shell

import kotlinx.coroutines.CoroutineScope
import net.prototux.dotlens.ui.apps.AppsModels
import net.prototux.dotlens.ui.console.ConsoleModel
import net.prototux.dotlens.ui.dashboard.DashboardModel
import net.prototux.dotlens.ui.devices.BackgroundModel
import net.prototux.dotlens.ui.devices.DevicesModel
import net.prototux.dotlens.ui.evenai.EvenAiModel
import net.prototux.dotlens.ui.firmware.FirmwareModel
import net.prototux.dotlens.ui.glasses.GlassesSettingsModel
import net.prototux.dotlens.ui.graph.AppGraph
import net.prototux.dotlens.ui.health.HealthModel
import net.prototux.dotlens.ui.home.HomeModel
import net.prototux.dotlens.ui.notifications.NotificationsModel
import net.prototux.dotlens.ui.onboarding.FirstRunModel
import net.prototux.dotlens.ui.plugins.PluginsModel
import net.prototux.dotlens.ui.providers.ProvidersModel
import net.prototux.dotlens.ui.settings.SettingsModel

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
