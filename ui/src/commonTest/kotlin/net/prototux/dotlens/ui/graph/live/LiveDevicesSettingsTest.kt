package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.data.config.InputConfig
import net.prototux.nothingeven.core.device.Capabilities
import net.prototux.nothingeven.core.device.GlassesDriver
import net.prototux.nothingeven.core.device.GlassesEvent
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.GlassesSettings
import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.Hand
import net.prototux.nothingeven.core.device.InputSource
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.OpenResult
import net.prototux.nothingeven.core.device.Port
import net.prototux.nothingeven.core.device.PortKey
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.SettingChange
import net.prototux.nothingeven.core.device.SettingsPort
import net.prototux.nothingeven.core.device.ShortcutAction
import net.prototux.nothingeven.core.device.ShortcutConfig
import net.prototux.nothingeven.core.device.ShortcutPattern
import net.prototux.nothingeven.core.device.SurfaceSpec
import net.prototux.nothingeven.core.link.Advert
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.link.BleCentral
import net.prototux.nothingeven.core.link.GattLink
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.core.link.ScanFilter
import net.prototux.nothingeven.core.providers.ProviderSet
import net.prototux.nothingeven.ui.graph.BackendMode
import kotlin.test.Test
import kotlin.test.assertEquals

/** Glasses settings applied from the screens are kept in the config (D25); the matrix goes through the input feature (I34). */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveDevicesSettingsTest {
    private class FakeSettingsPort : SettingsPort {
        val applied = mutableListOf<SettingChange>()
        override val settings = MutableStateFlow<GlassesSettings?>(GlassesSettings())

        override suspend fun apply(change: SettingChange): PortResult {
            applied += change
            val s = settings.value ?: GlassesSettings()
            settings.value = when (change) {
                is SettingChange.Brightness -> s.copy(brightness = change.level, autoBrightness = change.auto)
                is SettingChange.Shortcuts -> s.copy(shortcuts = change.shortcuts)
                else -> s
            }
            return PortResult.Ok
        }
    }

    private class FakeDriver(private val settingsPort: FakeSettingsPort) : GlassesDriver {
        override val model = GlassesModel.G2
        override val caps = MutableStateFlow(Capabilities(GlassesModel.G2, ports = setOf(SettingsPort)))
        override val status = MutableStateFlow(GlassesStatus(links = mapOf(Lens.Left to LinkState.Ready, Lens.Right to LinkState.Ready)))
        override val events = MutableSharedFlow<GlassesEvent>()

        override suspend fun run() = awaitCancellation()

        @Suppress("UNCHECKED_CAST")
        override fun <P : Port> port(key: PortKey<P>): P? = if (key == SettingsPort) settingsPort as P else null

        override suspend fun openSurface(spec: SurfaceSpec): OpenResult = OpenResult.Failed(PortResult.Unsupported)
    }

    private class FakeBackend : Backend {
        override val mode = BackendMode.Simulator
        override val pairing = ObservablePairingStore()
        private val central = object : BleCentral {
            override fun scan(filter: ScanFilter): Flow<Advert> = emptyFlow()
            override fun link(addr: BdAddr): GattLink = error("not used")
        }

        override fun central(): BleCentral = central
        override fun close() = Unit
    }

    private val port = FakeSettingsPort()
    private val config = MemoryConfigStore()

    private fun TestScope.devices(): LiveDevices {
        val settings = ConfigSettingsStore(config, backgroundScope)
        return LiveDevices(
            scope = backgroundScope,
            backends = mapOf(BackendMode.Simulator to FakeBackend()),
            initial = BackendMode.Simulator,
            newSession = { featureSession(FakeDriver(port), ProviderSet.Empty, SettingsFeatureConfig(settings.config)) },
            log = {},
            memory = settings,
        ).also { runCurrent() }
    }

    @Test
    fun theMatrixIsSentOnceByTheInputFeatureAndKept() = runTest {
        val devices = devices()
        val matrix = listOf(ShortcutConfig(InputSource.Ring, ShortcutPattern.LongPress, ShortcutAction.EvenAi, Hand.Left))
        val result = async { devices.applySetting(SettingChange.Shortcuts(matrix)) }
        runCurrent()
        assertEquals(PortResult.Ok, result.await())
        assertEquals(listOf<SettingChange>(SettingChange.Shortcuts(matrix)), port.applied)
        assertEquals(InputConfig("left", listOf("ring.long_press=even_ai")), config.config.value.input)
    }

    @Test
    fun aGlassesSettingIsAppliedOnceAndKeptForTheNextConnect() = runTest {
        val devices = devices()
        assertEquals(PortResult.Ok, devices.applySetting(SettingChange.Brightness(40, auto = false)))
        runCurrent()
        assertEquals(listOf<SettingChange>(SettingChange.Brightness(40, false)), port.applied, "the settings feature sees it applied")
        assertEquals(40, config.config.value.display.brightness)
    }
}
