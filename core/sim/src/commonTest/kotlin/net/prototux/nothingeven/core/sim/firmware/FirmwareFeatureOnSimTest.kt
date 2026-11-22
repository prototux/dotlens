package net.prototux.nothingeven.core.sim.firmware

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import net.prototux.nothingeven.core.data.firmware.FirmwarePackages
import net.prototux.nothingeven.core.data.firmware.StoredPackage
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.device.PairingStore
import net.prototux.nothingeven.core.device.UnknownFrame
import net.prototux.nothingeven.core.device.UnknownLog
import net.prototux.nothingeven.core.device.firmware.FirmwareDevice
import net.prototux.nothingeven.core.device.firmware.FirmwareFile
import net.prototux.nothingeven.core.device.firmware.FlashTarget
import net.prototux.nothingeven.core.features.firmware.FirmwareDeps
import net.prototux.nothingeven.core.features.firmware.FirmwareFeature
import net.prototux.nothingeven.core.features.firmware.FirmwareState
import net.prototux.nothingeven.core.features.firmware.LinkQualityMonitor
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.core.link.MonotonicClock
import net.prototux.nothingeven.core.sim.GlassesSim
import net.prototux.nothingeven.core.sim.SimWorld
import net.prototux.nothingeven.device.g2.G2Driver
import net.prototux.nothingeven.device.g2.G2DriverConfig
import net.prototux.nothingeven.device.g2.firmware.EvenPackageInspector
import net.prototux.nothingeven.device.g2.firmware.SimOtaImage
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** The firmware feature, the real driver and inspector, and the simulated glasses: import to restart. */
@OptIn(ExperimentalCoroutinesApi::class)
class FirmwareFeatureOnSimTest {
    private class MemoryPackages : FirmwarePackages {
        private val files = linkedMapOf<String, FirmwareFile>()

        override suspend fun add(name: String, bytes: ByteArray): StoredPackage {
            val id = "pkg${files.size}"
            files[id] = FirmwareFile(name, bytes, sha256 = id, crc32 = 0, zipEntries = null)
            return StoredPackage(id, name, bytes.size.toLong(), Instant.fromEpochSeconds(0))
        }

        override suspend fun list() = files.map { (id, f) -> StoredPackage(id, f.name, f.bytes.size.toLong(), Instant.fromEpochSeconds(0)) }
        override suspend fun read(id: String) = files[id]
        override suspend fun delete(id: String) {
            files.remove(id)
        }
    }

    @Test
    fun anImportedSimulatorImageIsCheckedConfirmedAndInstalled() = runTest {
        val world = SimWorld(backgroundScope, testScheduler.timeSource)
        val glasses = GlassesSim(world)
        val clock = MonotonicClock(Instant.fromEpochSeconds(1_700_000_000), testScheduler.timeSource)
        val quality = LinkQualityMonitor(testScheduler.timeSource)
        val driver = G2Driver(world.central(), pairing(glasses), NO_UNKNOWN_LOG, G2DriverConfig({ Duration.ZERO }, clock, clock, metrics = quality::record))
        backgroundScope.launch { driver.run() }
        withTimeout(STEP) { driver.status.first { s -> Lens.entries.all { s.links[it] == LinkState.Ready } && s.battery.isNotEmpty() } }

        val feature = FirmwareFeature(
            FirmwareDeps(
                packages = MemoryPackages(),
                inspector = EvenPackageInspector(),
                glasses = { driver },
                linkQuality = quality::assess,
            ),
        )
        backgroundScope.launch { feature.run() }
        feature.importPackage("g2-2.4.2.10.bin", SimOtaImage.build("G2", "2.4.2.10", ByteArray(3000) { 3 }))
        val entry = withTimeout(STEP) { feature.packages.first { it.isNotEmpty() } }.single()
        assertEquals("2.4.2.10", entry.info.version)

        feature.prepare(entry.stored.id, FirmwareDevice.Glasses)
        val waiting = withTimeout(STEP) { feature.state.first { it !is FirmwareState.Idle && it !is FirmwareState.Checking } }
        val confirm = assertIs<FirmwareState.AwaitingConfirmation>(waiting, "$waiting")
        assertEquals(FlashTarget.Simulator, confirm.plan.target)
        assertNull(confirm.phrase)
        assertEquals(emptyList(), glasses.ota.view.value.installed, "nothing sent before the confirmation")

        feature.confirm()
        withTimeout(STEP) { feature.state.first { it is FirmwareState.Done || it is FirmwareState.Failed } }
            .let { assertIs<FirmwareState.Done>(it, "$it") }
        withTimeout(STEP) { driver.status.first { it.firmware[Lens.Right] == "2.4.2.10" } }
    }

    private fun pairing(glasses: GlassesSim) = object : PairingStore {
        private val p = Pairing(
            GlassesModel.G2,
            mapOf(Lens.Left to glasses.left.addr, Lens.Right to glasses.right.addr),
            pairedAt = Instant.fromEpochSeconds(1_700_000_000),
        )

        override suspend fun load(): Pairing = p
        override suspend fun save(pairing: Pairing) = Unit
        override suspend fun clear() = Unit
    }

    private companion object {
        val STEP = 120.seconds

        val NO_UNKNOWN_LOG = object : UnknownLog {
            override suspend fun record(frame: UnknownFrame) = Unit
        }
    }
}
