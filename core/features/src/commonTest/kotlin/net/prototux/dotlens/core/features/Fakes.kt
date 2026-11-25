package net.prototux.dotlens.core.features

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import net.prototux.dotlens.core.device.Capabilities
import net.prototux.dotlens.core.device.DashboardPort
import net.prototux.dotlens.core.device.DashboardWidget
import net.prototux.dotlens.core.device.GlassesDriver
import net.prototux.dotlens.core.device.GlassesEvent
import net.prototux.dotlens.core.device.GlassesModel
import net.prototux.dotlens.core.device.GlassesNotification
import net.prototux.dotlens.core.device.GlassesSettings
import net.prototux.dotlens.core.device.GlassesStatus
import net.prototux.dotlens.core.device.Lens
import net.prototux.dotlens.core.device.NotificationApp
import net.prototux.dotlens.core.device.NotificationDisplay
import net.prototux.dotlens.core.device.NotificationPort
import net.prototux.dotlens.core.device.OpenResult
import net.prototux.dotlens.core.device.Port
import net.prototux.dotlens.core.device.PortKey
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.SettingChange
import net.prototux.dotlens.core.device.SettingsPort
import net.prototux.dotlens.core.device.SurfaceSpec
import net.prototux.dotlens.core.device.MenuPort
import net.prototux.dotlens.core.device.NativeApp
import net.prototux.dotlens.core.link.LinkState
import net.prototux.dotlens.core.net.FeatureId
import net.prototux.dotlens.core.providers.ProviderSet
import net.prototux.dotlens.core.providers.Providers
import net.prototux.dotlens.core.providers.settings.SettingValue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

val T0: Instant = Instant.parse("2026-11-22T08:00:00Z")

class FakeDriver(private val ports: Map<PortKey<*>, Port>) : GlassesDriver {
    override val model = GlassesModel.G2
    override val caps = MutableStateFlow(Capabilities(GlassesModel.G2, ports = ports.keys))
    override val status = MutableStateFlow(GlassesStatus())
    override val events = MutableSharedFlow<GlassesEvent>()

    override suspend fun run(): Unit = awaitCancellation()

    @Suppress("UNCHECKED_CAST")
    override fun <P : Port> port(key: PortKey<P>): P? = ports[key] as P?

    override suspend fun openSurface(spec: SurfaceSpec): OpenResult = OpenResult.Failed(PortResult.Unsupported)

    fun links(left: LinkState, right: LinkState) {
        status.value = GlassesStatus(links = mapOf(Lens.Left to left, Lens.Right to right))
    }

    fun ready() = links(LinkState.Ready, LinkState.Ready)
}

class FakeConfig : FeatureConfigSource {
    private val flows = mutableMapOf<FeatureId, MutableStateFlow<Map<String, SettingValue>>>()

    fun flow(id: FeatureId) = flows.getOrPut(id) { MutableStateFlow(emptyMap()) }

    operator fun set(id: FeatureId, values: Map<String, SettingValue>) {
        flow(id).value = values
    }

    override fun settings(id: FeatureId) = flow(id)
}

class FakeDashboard : DashboardPort {
    val pushes = mutableListOf<List<DashboardWidget>>()
    var clears = 0
    var answer: (DashboardWidget) -> PortResult = { PortResult.Ok }

    override suspend fun push(widgets: List<DashboardWidget>): PortResult {
        pushes += widgets
        return answer(widgets.single())
    }

    override suspend fun clearAll(): PortResult {
        clears++
        return PortResult.Ok
    }
}

class FakeNotifications : NotificationPort {
    val shown = mutableListOf<GlassesNotification>()
    val allowLists = mutableListOf<List<NotificationApp>>()
    var answer: PortResult = PortResult.Ok

    override suspend fun notify(n: GlassesNotification): PortResult {
        if (answer == PortResult.Ok) shown += n
        return answer
    }

    override suspend fun setAllowed(apps: List<NotificationApp>): PortResult {
        allowLists += apps
        return PortResult.Ok
    }

    var allowAll = 0

    override suspend fun allowAllApps(): PortResult {
        allowAll++
        return PortResult.Ok
    }

    val displays = mutableListOf<NotificationDisplay>()

    override suspend fun setDisplay(display: NotificationDisplay): PortResult {
        displays += display
        return PortResult.Ok
    }
}

class FakeSettings(initial: GlassesSettings? = null) : SettingsPort {
    override val settings = MutableStateFlow(initial)
    val applied = mutableListOf<SettingChange>()
    var answer: (SettingChange) -> PortResult = { PortResult.Ok }

    override suspend fun apply(change: SettingChange): PortResult {
        applied += change
        return answer(change)
    }
}

class FakeMenu : MenuPort {
    val menus = mutableListOf<List<NativeApp>>()

    override suspend fun setMenu(apps: List<NativeApp>): PortResult {
        menus += apps
        return PortResult.Ok
    }
}

/** A host over fake ports, virtual time and a wall clock that follows it. */
class Harness(
    private val scope: TestScope,
    ports: Map<PortKey<*>, Port>,
    vararg features: Feature,
    providers: Providers = ProviderSet.Empty,
) {
    val driver = FakeDriver(ports)
    val config = FakeConfig()
    val notifications = MutableSharedFlow<GlassesNotification>(extraBufferCapacity = 64)
    val logs = mutableListOf<String>()

    /** The host's pause (D47, a firmware update running). */
    val paused = MutableStateFlow(false)
    val clock = object : Clock {
        override fun now(): Instant = T0 + scope.testScheduler.currentTime.milliseconds
    }
    val host = FeatureHost(
        driver, FeatureRegistry(features.toList()), providers, config, notifications, clock,
        scope.testScheduler.timeSource, restartDelay = 30.seconds, log = { logs += it }, paused = paused,
    )

    fun start() {
        scope.backgroundScope.launch { host.run() }
        scope.testScheduler.runCurrent()
    }

    fun ready() {
        driver.ready()
        scope.testScheduler.runCurrent()
    }

    /** A loss of the primary (right) lens, the reconnect and the revive: a glasses-level revive. */
    fun reconnect() {
        driver.links(LinkState.Ready, LinkState.Recovering)
        scope.testScheduler.runCurrent()
        driver.links(LinkState.Ready, LinkState.Reviving)
        scope.testScheduler.runCurrent()
        ready()
    }
}

fun notification(appId: String, id: Long, title: String = "t$id") =
    GlassesNotification(id, appId, appId, title, "body", T0)
