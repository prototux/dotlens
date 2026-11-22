package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import net.prototux.nothingeven.core.device.GlassesDriver
import net.prototux.nothingeven.core.device.GlassesNotification
import net.prototux.nothingeven.core.features.FeatureConfigSource
import net.prototux.nothingeven.core.features.FeatureHost
import net.prototux.nothingeven.core.features.FeatureRegistry
import net.prototux.nothingeven.core.features.dashboard.DashboardFeature
import net.prototux.nothingeven.core.features.menu.MenuFeature
import net.prototux.nothingeven.core.features.notifications.NotificationsFeature
import net.prototux.nothingeven.core.features.settings.SettingsFeature
import net.prototux.nothingeven.core.providers.Providers

/** One driver on one backend, with the features that feed it. [dashboard] is the refresh-now handle. */
class GlassesSession(
    val driver: GlassesDriver,
    val features: FeatureHost? = null,
    val dashboard: DashboardFeature? = null,
) {
    /** Runs the driver and the features; returns when the driver does (nothing paired), cancelling the features. */
    suspend fun run() {
        coroutineScope {
            val feeding = features?.let { host -> launch { host.run() } }
            driver.run()
            feeding?.cancel()
        }
    }
}

/** A session with the P2 features (settings, menu, notifications, dashboard) feeding [driver]. */
fun featureSession(
    driver: GlassesDriver,
    providers: Providers,
    config: FeatureConfigSource,
    phoneNotifications: Flow<GlassesNotification> = emptyFlow(),
    log: (String) -> Unit = {},
): GlassesSession {
    val dashboard = DashboardFeature()
    val registry = FeatureRegistry(listOf(SettingsFeature(), MenuFeature(), NotificationsFeature(), dashboard))
    val host = FeatureHost(driver, registry, providers, config, phoneNotifications, log = log)
    return GlassesSession(driver, host, dashboard)
}
