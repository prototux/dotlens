package net.prototux.nothingeven.cli

import java.time.ZoneId
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.GlassesNotification
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.device.PairingStore
import net.prototux.nothingeven.core.device.UnknownFrame
import net.prototux.nothingeven.core.device.UnknownLog
import net.prototux.nothingeven.core.features.FeatureConfigSource
import net.prototux.nothingeven.core.features.FeatureHost
import net.prototux.nothingeven.core.features.FeatureRegistry
import net.prototux.nothingeven.core.features.dashboard.DashboardFeature
import net.prototux.nothingeven.core.features.notifications.NotificationsFeature
import net.prototux.nothingeven.core.features.settings.SettingsFeature
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.core.link.MonotonicClock
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.ProviderSet
import net.prototux.nothingeven.core.providers.calendar.CalendarEvent
import net.prototux.nothingeven.core.providers.calendar.CalendarProvider
import net.prototux.nothingeven.core.providers.news.NewsItem
import net.prototux.nothingeven.core.providers.news.NewsProvider
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.stocks.Quote
import net.prototux.nothingeven.core.providers.stocks.StocksProvider
import net.prototux.nothingeven.core.providers.weather.WeatherCondition
import net.prototux.nothingeven.core.providers.weather.WeatherProvider
import net.prototux.nothingeven.core.providers.weather.WeatherReport
import net.prototux.nothingeven.core.sim.GlassesSim
import net.prototux.nothingeven.core.sim.GlassesView
import net.prototux.nothingeven.core.sim.SimWorld
import net.prototux.nothingeven.device.g2.G2Driver
import net.prototux.nothingeven.device.g2.G2DriverConfig

/**
 * `ne sim-features`: the P2 features (settings, menu, notifications, dashboard) through the real FeatureHost,
 * driver and link engine against the simulated G2, in real time, with fixed demo providers (no network).
 * Prints what the simulated glasses show; exit code 0 when every feature had its effect.
 */
class SimFeatures(private val verbose: Boolean) {
    private val start = TimeSource.Monotonic.markNow()
    private var failures = 0

    fun run(): Int = runBlocking {
        val simScope = CoroutineScope(coroutineContext + Job(coroutineContext[Job]))
        val world = SimWorld(simScope)
        val glasses = GlassesSim(world)
        val driver = G2Driver(world.central(), pairing(glasses), QuietUnknownLog(), config())
        val phone = MutableSharedFlow<GlassesNotification>(extraBufferCapacity = 8)
        val registry = FeatureRegistry.builtIn()
        val host = FeatureHost(driver, registry, demoProviders(), demoConfig(), phone, log = ::log)
        val link = launch { driver.run() }
        val features = launch { host.run() }

        check("connect and init") { driver.status.first { s -> Lens.entries.all { s.links[it] == LinkState.Ready } } }
        check("menu") { glasses.view.first { it.menu.appIds.isNotEmpty() && 266 in it.menu.appIds } }
        check("settings") { glasses.view.first { it.settings.brightness == 40 && it.settings.headUpAngle == 45 } }
        check("dashboard") {
            glasses.view.first { v -> v.dashboard.weather != null && v.dashboard.schedule.isNotEmpty() && v.dashboard.stocks.isNotEmpty() && v.dashboard.news.isNotEmpty() }
        }
        check("notification allow-list and a phone notification") {
            phone.emit(notification())
            glasses.view.first { v -> v.notifications.shown.any { "Build finished" in it } }
        }

        printView(glasses.view.value)
        println("\nFeature states: ${host.states.value}")
        registry.features.filterIsInstance<SettingsFeature>().forEach { println("Settings feature: ${it.status.value}") }
        features.cancelAndJoin()
        link.cancelAndJoin()
        simScope.cancel()
        println(if (failures == 0) "\nsim-features: OK" else "\nsim-features: $failures step(s) failed")
        if (failures == 0) 0 else 1
    }

    private suspend fun check(name: String, wait: suspend () -> Any) {
        val ok = withTimeoutOrNull(STEP_TIMEOUT) { wait() } != null
        if (!ok) failures++
        say("== $name: ${if (ok) "ok" else "FAILED"}")
    }

    private fun printView(v: GlassesView) {
        println("\nWhat the simulated glasses show:")
        println("  menu        ${v.menu.appIds}${if (v.menu.problems.isEmpty()) "" else "  problems ${v.menu.problems}"}")
        println("  settings    brightness ${v.settings.brightness}, head-up ${v.settings.headUpEnabled} at ${v.settings.headUpAngle}°")
        v.dashboard.weather?.let { println("  weather     ${it.temperature}° type ${it.type} \"${it.text}\"") }
        v.dashboard.schedule.values.forEach { println("  calendar    ${it.time} ${it.title} @ ${it.location}") }
        v.dashboard.stocks.values.forEach { println("  stock       ${it.code} ${it.price} (${it.changePercent} %), ${it.chart.size} chart points") }
        v.dashboard.news.values.forEach { println("  news        ${it.title} (${it.source})") }
        println("  dashboard   ${v.dashboard.pushes} pushes, ${v.dashboard.rejected} rejected, ${v.dashboard.clears} clear-all")
        v.notifications.shown.forEach { println("  notified    $it") }
        v.files.keys.forEach { println("  file        $it") }
    }

    private fun demoProviders(): ProviderSet {
        val now = Clock.System.now()
        return ProviderSet.Builder()
            .add(WeatherProvider, object : WeatherProvider {
                override suspend fun current() =
                    ProviderResult.Ok(WeatherReport(14.5, WeatherCondition.Clouds, night = false, "broken clouds", "Lyon"))
            })
            .add(CalendarProvider, object : CalendarProvider {
                override suspend fun events(from: Instant, until: Instant) = ProviderResult.Ok(
                    listOf(CalendarEvent("Standup", now + 1.hours, now + 1.hours + 15.minutes, "Room 2", allDay = false)),
                )
            })
            .add(StocksProvider, object : StocksProvider {
                override suspend fun quotes() = ProviderResult.Ok(listOf(Quote("ACME", 123.45, 1.2), Quote("INIT", 9.87, -0.4)))
            })
            .add(NewsProvider, object : NewsProvider {
                override suspend fun headlines() = ProviderResult.Ok(
                    listOf(
                        NewsItem("Glasses run on a self-hosted stack", "Demo Wire", "No cloud needed.", "https://news.example/1", now),
                        NewsItem("Simulator passes the dashboard test", "Demo Wire", "All widgets shown.", "https://news.example/2", now),
                    ),
                )
            })
            .build()
    }

    /** The config the features would read from config.toml; [DEMO_APP] is the only allowed app. */
    private fun demoConfig() = FeatureConfigSource { id ->
        flowOf(
            when (id) {
                SettingsFeature.ID -> mapOf(
                    "brightness" to SettingValue.Integer(40),
                    "head_up" to SettingValue.Flag(true),
                    // The sim reports head-up on at 30°; 45 differs, so the feature sends it (unchanged values are skipped).
                    "head_up_angle" to SettingValue.Integer(45),
                )
                NotificationsFeature.ID -> mapOf(
                    "enabled" to SettingValue.Flag(true),
                    "apps" to SettingValue.Pairs(listOf(DEMO_APP to "CI")),
                )
                DashboardFeature.ID -> mapOf("refresh_s" to SettingValue.Real(600.0))
                else -> emptyMap()
            },
        )
    }

    private fun notification() = GlassesNotification(
        id = 1,
        appId = DEMO_APP,
        appName = "CI",
        title = "Build finished",
        body = "All P2 targets are green.",
        postedAt = Clock.System.now(),
    )

    private fun config() = G2DriverConfig(
        utcOffset = { at -> ZoneId.systemDefault().rules.getOffset(java.time.Instant.ofEpochSecond(at.epochSeconds)).totalSeconds.seconds },
        engineClock = MonotonicClock(),
        log = { if (verbose) say("  $it") },
    )

    private fun log(line: String) {
        if (verbose) say("  $line")
    }

    private fun say(line: String) = println("[%7.3f s] %s".format(start.elapsedNow().inWholeMilliseconds / 1000.0, line))

    private fun pairing(glasses: GlassesSim) = object : PairingStore {
        private val p = Pairing(GlassesModel.G2, mapOf(Lens.Left to glasses.left.addr, Lens.Right to glasses.right.addr), pairedAt = Clock.System.now())

        override suspend fun load(): Pairing = p
        override suspend fun save(pairing: Pairing) = Unit
        override suspend fun clear() = Unit
    }

    private inner class QuietUnknownLog : UnknownLog {
        override suspend fun record(frame: UnknownFrame) {
            if (verbose) say("  unknown frame: $frame")
        }
    }

    private companion object {
        const val DEMO_APP = "org.example.ci"
        val STEP_TIMEOUT = 15.seconds
    }
}
