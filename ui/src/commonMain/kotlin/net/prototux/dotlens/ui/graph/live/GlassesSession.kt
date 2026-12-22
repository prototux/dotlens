package net.prototux.dotlens.ui.graph.live

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import net.prototux.dotlens.core.device.GlassesDriver
import net.prototux.dotlens.core.device.GlassesNotification
import net.prototux.dotlens.core.device.RingDriver
import net.prototux.dotlens.core.features.FeatureConfigSource
import net.prototux.dotlens.core.features.FeatureHost
import net.prototux.dotlens.core.features.FeatureRegistry
import net.prototux.dotlens.core.features.evenai.EvenAiDeps
import net.prototux.dotlens.core.features.evenai.EvenAiFeature
import net.prototux.dotlens.core.features.dashboard.DashboardFeature
import net.prototux.dotlens.core.features.input.InputFeature
import net.prototux.dotlens.core.features.menu.MenuFeature
import net.prototux.dotlens.core.features.notifications.NotificationsFeature
import net.prototux.dotlens.core.features.plugins.PluginHost
import net.prototux.dotlens.core.features.plugins.PluginRegistry
import net.prototux.dotlens.core.features.settings.SettingsFeature
import net.prototux.dotlens.core.providers.Providers
import kotlin.time.Duration
import kotlin.time.Instant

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
    /** The P5 native apps on this driver; null when the graph built none. */
    val apps: NativeFeatures? = null,
    /** The P8 plugins on this driver; null when the graph built none. */
    val plugins: PluginHost? = null,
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
            val plugging = plugins?.let { host -> launch { host.run() } }
            driver.run()
            feeding?.cancel()
            plugging?.cancel()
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
 * A session with the built-in features (settings, input, menu, notifications, dashboard, Even AI when [evenAi]
 * is given, the P5 native apps when [apps] is) feeding [driver], and [ring]. With both, Even AI's app tools act
 * on this session's QuickList, notes and Navigate. While [paused] is true (a firmware update or its simulator run,
 * `FirmwareGraph.flashing.active`, D47) the features stop and start again after. With [plugins] the glasses menu
 * lists them and a [PluginHost] runs them, stopped too while [paused].
 */
fun featureSession(
    driver: GlassesDriver,
    providers: Providers,
    config: FeatureConfigSource,
    phoneNotifications: Flow<GlassesNotification> = emptyFlow(),
    log: (String) -> Unit = {},
    ring: RingDriver? = null,
    evenAi: EvenAiDeps? = null,
    apps: NativeAppsGraph? = null,
    paused: Flow<Boolean> = flowOf(false),
    plugins: PluginRegistry? = null,
    utcOffset: (Instant) -> Duration = { Duration.ZERO },
    dismissedNotifications: Flow<Long> = emptyFlow(),
): GlassesSession {
    val dashboard = DashboardFeature(apps?.let { it::positions } ?: { null })
    val input = InputFeature()
    val native = apps?.features()
    val assistant = evenAi?.let { deps -> EvenAiFeature(native?.let { deps.withApps(it.evenAiApps()) } ?: deps) }
    val registry = FeatureRegistry(
        listOfNotNull(SettingsFeature(), input, MenuFeature(plugins?.let { it::menuEntries } ?: { emptyList() }), NotificationsFeature(), dashboard, assistant) + native?.all.orEmpty(),
    )
    val all = apps?.let { CombinedProviders(providers, it.providers) } ?: providers
    val host = FeatureHost(driver, registry, all, config, phoneNotifications, log = log, paused = paused, dismissedNotifications = dismissedNotifications)
    val pluginHost = plugins?.let { PluginHost(driver, it, all, utcOffset = utcOffset, log = log, paused = paused) }
    return GlassesSession(driver, host, dashboard, ring, log, input, assistant, native, pluginHost)
}
