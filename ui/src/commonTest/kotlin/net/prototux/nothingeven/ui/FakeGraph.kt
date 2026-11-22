package net.prototux.nothingeven.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import net.prototux.nothingeven.core.device.Capabilities
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.GlassesSettings
import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.NotificationApp
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.RingStatus
import net.prototux.nothingeven.core.device.SettingChange
import net.prototux.nothingeven.core.device.UnknownFrame
import net.prototux.nothingeven.core.link.Advert
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.BackendMode
import net.prototux.nothingeven.ui.graph.DeviceBackend
import net.prototux.nothingeven.ui.graph.Diagnostics
import net.prototux.nothingeven.ui.graph.EndpointTester
import net.prototux.nothingeven.ui.graph.LogLine
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.SettingsStore
import net.prototux.nothingeven.ui.model.AppSettings
import net.prototux.nothingeven.ui.model.Endpoint
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

val LEFT = BdAddr.of("02:00:00:00:02:01")
val RIGHT = BdAddr.of("02:00:00:00:02:02")
val RING = BdAddr.of("02:00:00:00:03:01")

fun pairing(ring: BdAddr? = null) =
    Pairing(GlassesModel.G2, mapOf(Lens.Left to LEFT, Lens.Right to RIGHT), ring, Instant.fromEpochSeconds(0))

/** Records every call that would reach the glasses, so tests can assert that none happened. */
class FakeDevices : DeviceBackend {
    override val mode = MutableStateFlow(BackendMode.Bluetooth)
    override val modes = setOf(BackendMode.Bluetooth, BackendMode.Simulator)
    override val backendError = MutableStateFlow<String?>(null)
    override val pairing = MutableStateFlow<Pairing?>(null)
    override val glasses = MutableStateFlow(GlassesStatus())
    override val capabilities = MutableStateFlow<Capabilities?>(null)
    override val ring = MutableStateFlow<RingStatus?>(null)
    override val glassesSettings = MutableStateFlow<GlassesSettings?>(null)

    var adverts: Flow<Advert> = emptyFlow()
    var result: PortResult = PortResult.Ok

    /** How long each port call takes (virtual time). */
    var portDelay: Duration = Duration.ZERO

    val calls = mutableListOf<String>()
    val applied = mutableListOf<SettingChange>()
    val allowLists = mutableListOf<List<NotificationApp>>()

    override fun scan(): Flow<Advert> = adverts.also { calls += "scan" }

    override suspend fun setMode(mode: BackendMode): Outcome {
        calls += "setMode $mode"
        this.mode.value = mode
        return Outcome.Ok()
    }

    override suspend fun pairGlasses(left: BdAddr, right: BdAddr): Outcome {
        calls += "pairGlasses $left $right"
        pairing.value = Pairing(GlassesModel.G2, mapOf(Lens.Left to left, Lens.Right to right), null, Instant.fromEpochSeconds(0))
        return Outcome.Ok()
    }

    override suspend fun forgetGlasses(): Outcome = Outcome.Ok().also { calls += "forgetGlasses"; pairing.value = null }

    override suspend fun pairRing(addr: BdAddr): Outcome = Outcome.Ok().also { calls += "pairRing $addr" }

    override suspend fun forgetRing(): Outcome = Outcome.Ok().also { calls += "forgetRing" }

    override suspend fun applySetting(change: SettingChange): PortResult = port("apply") { applied += change }

    override suspend fun setAllowedApps(apps: List<NotificationApp>): PortResult = port("setAllowedApps") { allowLists += apps }

    override suspend fun sendTestNotification(): PortResult = port("testNotification") {}

    override suspend fun refreshDashboard(): PortResult = port("refreshDashboard") {}

    private suspend fun port(name: String, record: () -> Unit): PortResult {
        calls += name
        delay(portDelay)
        record()
        return result
    }
}

class FakeSettings(initial: AppSettings = AppSettings()) : SettingsStore {
    override val settings = MutableStateFlow(initial)
    var failUpdates = false
    var updates = 0

    override suspend fun update(transform: (AppSettings) -> AppSettings): Outcome {
        if (failUpdates) return Outcome.Failed("disk full")
        updates++
        settings.update(transform)
        return Outcome.Ok()
    }

    override suspend fun export(): Outcome = Outcome.Ok("saved to /tmp/x")

    override suspend fun import(): Outcome = Outcome.Unsupported("no picker")
}

class FakeTester : EndpointTester {
    val tested = mutableListOf<Endpoint>()
    var answer: Outcome = Outcome.Ok("200 OK")

    override suspend fun test(endpoint: Endpoint): Outcome = answer.also { tested += endpoint }
}

class FakeDiagnostics : Diagnostics {
    override val log = MutableStateFlow<List<LogLine>>(emptyList())
    override val metrics = MutableStateFlow<Map<String, Int>>(emptyMap())
    override val unknownFrames = MutableStateFlow<List<UnknownFrame>>(emptyList())
    var cleared = 0

    override fun clear() {
        cleared++
    }
}

class FakeGraph : AppGraph {
    override val devices = FakeDevices()
    override val settings = FakeSettings()
    override val endpoints = FakeTester()
    override val diagnostics = FakeDiagnostics()
    override val installedApps = MutableStateFlow<List<NotificationApp>>(emptyList())
}

/**
 * Runs the models' work to completion. The models run in `backgroundScope`, which `advanceUntilIdle` ignores
 * (it stops once no foreground task is left), so virtual time is stepped over the background work instead.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun TestScope.settle(max: Duration = 1.minutes) {
    advanceTimeBy(max)
    runCurrent()
}
