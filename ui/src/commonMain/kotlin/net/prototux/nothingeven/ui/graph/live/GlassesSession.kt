package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import net.prototux.nothingeven.core.device.GlassesDriver
import net.prototux.nothingeven.core.device.GlassesNotification
import net.prototux.nothingeven.core.device.RingDriver
import net.prototux.nothingeven.core.features.FeatureConfigSource
import net.prototux.nothingeven.core.features.FeatureHost
import net.prototux.nothingeven.core.features.FeatureRegistry
import net.prototux.nothingeven.core.features.evenai.EvenAiDeps
import net.prototux.nothingeven.core.features.evenai.EvenAiFeature
import net.prototux.nothingeven.core.features.dashboard.DashboardFeature
import net.prototux.nothingeven.core.features.input.InputFeature
import net.prototux.nothingeven.core.features.menu.MenuFeature
import net.prototux.nothingeven.core.features.notifications.NotificationsFeature
import net.prototux.nothingeven.core.features.settings.SettingsFeature
import net.prototux.nothingeven.core.providers.Providers

/**
 * One driver on one backend, with the features that feed it and the paired ring's own link. [dashboard] is the
 * refresh-now handle; [input] sends the shortcut matrix (decision I34) and reports its result.
 */
class GlassesSession(
    val driver: GlassesDriver,
    val features: FeatureHost? = null,
    val dashboard: DashboardFeature? = null,
    val ring: RingDriver? = null,
    private val log: (String) -> Unit = {},
    val input: InputFeature? = null,
    /** Even AI on this driver; null when the graph built none (no history or providers). */
    val evenAi: EvenAiFeature? = null,
) {
    /**
     * Runs the driver, the features and the ring. The features stop when the driver returns (no glasses paired);
     * the ring keeps its link until the session is cancelled, since battery and health need no glasses.
     */
    suspend fun run() {
        coroutineScope {
            val ringing = ring?.let { r -> launch { runRing(r) } }
            runGlasses()
            ringing?.join()
        }
    }

    /**
     * The driver and its features without the ring, for a host that supervises [ring] itself (Android's
     * `LinkSupervisor`, which also counts the ring for the wake lock).
     */
    suspend fun runGlasses() {
        coroutineScope {
            val feeding = features?.let { host -> launch { host.run() } }
            driver.run()
            feeding?.cancel()
        }
    }

    /** A failing ring link must not take the glasses down with it. */
    private suspend fun runRing(ring: RingDriver) {
        try {
            ring.run()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("ring driver stopped: ${e.message ?: e::class.simpleName}")
        }
    }
}

/**
 * A session with the built-in features (settings, input, menu, notifications, dashboard, and Even AI when
 * [evenAi] is given) feeding [driver], and [ring].
 */
fun featureSession(
    driver: GlassesDriver,
    providers: Providers,
    config: FeatureConfigSource,
    phoneNotifications: Flow<GlassesNotification> = emptyFlow(),
    log: (String) -> Unit = {},
    ring: RingDriver? = null,
    evenAi: EvenAiDeps? = null,
): GlassesSession {
    val dashboard = DashboardFeature()
    val input = InputFeature()
    val assistant = evenAi?.let(::EvenAiFeature)
    val registry = FeatureRegistry(listOfNotNull(SettingsFeature(), input, MenuFeature(), NotificationsFeature(), dashboard, assistant))
    val host = FeatureHost(driver, registry, providers, config, phoneNotifications, log = log)
    return GlassesSession(driver, host, dashboard, ring, log, input, assistant)
}
