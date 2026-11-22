package net.prototux.nothingeven.core.features.firmware

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.data.firmware.FirmwareImportException
import net.prototux.nothingeven.core.data.firmware.FirmwarePackages
import net.prototux.nothingeven.core.data.firmware.StoredPackage
import net.prototux.nothingeven.core.device.FirmwareImage
import net.prototux.nothingeven.core.device.GlassesDriver
import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.RingDriver
import net.prototux.nothingeven.core.device.RingStatus
import net.prototux.nothingeven.core.device.firmware.FirmwareDevice
import net.prototux.nothingeven.core.device.firmware.FirmwareFile
import net.prototux.nothingeven.core.device.firmware.FirmwareInspector
import net.prototux.nothingeven.core.device.firmware.FlashTarget
import net.prototux.nothingeven.core.device.firmware.OtaFailure
import net.prototux.nothingeven.core.device.firmware.OtaPort
import net.prototux.nothingeven.core.device.firmware.OtaProgress
import net.prototux.nothingeven.core.device.firmware.OtaRequest
import net.prototux.nothingeven.core.device.firmware.OtaStep
import net.prototux.nothingeven.core.device.firmware.PackageFormat
import net.prototux.nothingeven.core.device.firmware.PackageInfo
import net.prototux.nothingeven.core.device.firmware.RealFlash
import net.prototux.nothingeven.core.device.firmware.RealFlashAuthorization
import net.prototux.nothingeven.core.device.firmware.RingDfuEngine
import net.prototux.nothingeven.core.device.firmware.RingDfuFailure
import net.prototux.nothingeven.core.device.firmware.RingDfuProgress
import net.prototux.nothingeven.core.features.FakeDriver
import net.prototux.nothingeven.core.features.T0
import net.prototux.nothingeven.core.link.LinkState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FirmwareFeatureTest {
    private class MemoryPackages : FirmwarePackages {
        val files = linkedMapOf<String, FirmwareFile>()
        var refuse = false

        override suspend fun add(name: String, bytes: ByteArray): StoredPackage {
            if (refuse) throw FirmwareImportException("disk full")
            val id = "id-$name"
            files[id] = FirmwareFile(name, bytes, id, 0, null)
            return StoredPackage(id, name, bytes.size.toLong(), T0)
        }

        override suspend fun list() = files.map { (id, f) -> StoredPackage(id, f.name, f.bytes.size.toLong(), T0) }
        override suspend fun read(id: String) = files[id]
        override suspend fun delete(id: String) {
            files.remove(id)
        }
    }

    /** Packages named `*.zip` are ring packages, everything else a simulator image of [version]. */
    private class NameInspector(var version: String? = "2.4.2.10") : FirmwareInspector {
        override fun inspect(file: FirmwareFile): PackageInfo =
            if (file.name.endsWith(".zip")) {
                PackageInfo(file.name, file.sha256, 0, 0, PackageFormat.NordicDfuZip, FirmwareDevice.Ring, version = "14", headerDecoded = true)
            } else {
                PackageInfo(file.name, file.sha256, 0, file.bytes.size.toLong(), PackageFormat.SimulatedG2Ota, FirmwareDevice.Glasses, "G2", version)
            }
    }

    /** Emits [script] for every install, then suspends forever when [hang]. */
    private class FakeOta(override val target: FlashTarget) : OtaPort {
        val requests = mutableListOf<OtaRequest>()
        val authorizations = mutableListOf<RealFlashAuthorization?>()
        var script: (OtaRequest) -> List<OtaProgress> = { listOf(OtaProgress.Step(OtaStep.Start), OtaProgress.Transferring(it.image.bytes.size.toLong(), it.image.bytes.size.toLong()), OtaProgress.Done(it.image.version)) }
        var hang = false

        override fun install(request: OtaRequest, authorization: RealFlashAuthorization?): Flow<OtaProgress> = flow {
            requests += request
            authorizations += authorization
            script(request).forEach { emit(it) }
            if (hang) awaitCancellation()
        }
    }

    private class FakeRing(status: RingStatus) : RingDriver {
        override val status = MutableStateFlow(status)
        override val health = emptyFlow<net.prototux.nothingeven.core.device.HealthRecord>()
        override suspend fun run(): Unit = awaitCancellation()
        override suspend fun registerWith(glasses: GlassesDriver) = PortResult.Ok
    }

    private class FakeDfu : RingDfuEngine {
        override val target = FlashTarget.Simulator
        var installs = 0

        /** What run [n] (from 1) reports. */
        var script: (n: Int) -> List<RingDfuProgress> = { listOf(RingDfuProgress.Starting, RingDfuProgress.Transferring(1, 2, 50), RingDfuProgress.Done) }

        override fun install(image: FirmwareImage, authorization: RealFlashAuthorization?): Flow<RingDfuProgress> {
            installs++
            return script(installs).asFlow()
        }
    }

    private val ready = GlassesStatus(
        links = mapOf(Lens.Left to LinkState.Ready, Lens.Right to LinkState.Ready),
        battery = mapOf(Lens.Right to 90),
        firmware = mapOf(Lens.Left to "2.2.2.202", Lens.Right to "2.2.2.208"),
    )

    private class Rig(
        val feature: FirmwareFeature,
        val ota: FakeOta,
        val driver: FakeDriver,
        val packages: MemoryPackages,
        val inspector: NameInspector,
        val logs: List<String>,
    )

    private fun TestScope.rig(
        target: FlashTarget = FlashTarget.Simulator,
        realFlash: Boolean = false,
        ring: RingDriver? = null,
        dfu: RingDfuEngine? = null,
        active: () -> List<String> = { emptyList() },
    ): Rig {
        val ota = FakeOta(target)
        val driver = FakeDriver(mapOf(OtaPort to ota)).also { it.status.value = ready }
        val packages = MemoryPackages()
        val inspector = NameInspector()
        val logs = mutableListOf<String>()
        val deps = FirmwareDeps(
            packages = packages,
            inspector = inspector,
            glasses = { driver },
            ring = { ring },
            ringDfu = { dfu },
            realFlashEnabled = { realFlash },
            activeSessions = active,
            linkQuality = { LinkQuality(Verdict.Pass, "fine") },
            log = { logs += it },
        )
        val feature = FirmwareFeature(deps)
        backgroundScope.launch { feature.run() }
        return Rig(feature, ota, driver, packages, inspector, logs)
    }

    private suspend fun TestScope.imported(r: Rig, name: String = "g2.bin", size: Int = 4096): String {
        r.feature.importPackage(name, ByteArray(size) { 1 })
        runCurrent()
        return r.feature.packages.first { list -> list.any { it.stored.name == name } }.first { it.stored.name == name }.stored.id
    }

    @Test
    fun nothingIsSentBeforeTheUserConfirms() = runTest {
        val r = rig()
        val id = imported(r)
        r.feature.prepare(id, FirmwareDevice.Glasses)
        runCurrent()
        val waiting = assertIs<FirmwareState.AwaitingConfirmation>(r.feature.state.value)
        assertNull(waiting.phrase, "the simulator needs an OK, not a typed phrase")
        assertEquals(FlashTarget.Simulator, waiting.plan.target)
        assertEquals(0, r.ota.requests.size)

        r.feature.confirm()
        runCurrent()
        assertIs<FirmwareState.Done>(r.feature.state.value)
        assertEquals(listOf<RealFlashAuthorization?>(null), r.ota.authorizations)
        assertEquals(false, r.feature.flashing.value)
    }

    @Test
    fun realGlassesStopAtTheDisabledNoticeWhateverTheConfigAndPhrase() = runTest {
        val r = rig(target = FlashTarget.Hardware, realFlash = true)
        val id = imported(r)
        r.feature.prepare(id, FirmwareDevice.Glasses)
        runCurrent()
        val disabled = assertIs<FirmwareState.RealFlashDisabled>(r.feature.state.value)
        assertEquals(RealFlash.NOTICE, disabled.notice)
        assertTrue("disabled in this version" in disabled.notice)
        r.feature.confirm(RealFlash.phrase(FirmwareDevice.Glasses, "2.4.2.10"))
        runCurrent()
        assertIs<FirmwareState.RealFlashDisabled>(r.feature.state.value)
        assertEquals(0, r.ota.requests.size)
    }

    @Test
    fun aBlockingCheckStopsAndForceOnlyLiftsTheVersionCheck() = runTest {
        val r = rig()
        val id = imported(r)
        r.inspector.version = "2.0.7.16"
        r.feature.prepare(id, FirmwareDevice.Glasses)
        runCurrent()
        val blocked = assertIs<FirmwareState.Blocked>(r.feature.state.value)
        assertEquals(listOf(CheckId.Version), blocked.checks.filter { it.blocking }.map { it.id })

        r.feature.prepare(id, FirmwareDevice.Glasses, force = true)
        runCurrent()
        assertIs<FirmwareState.AwaitingConfirmation>(r.feature.state.value)

        r.driver.status.value = ready.copy(battery = mapOf(Lens.Right to 20))
        r.feature.prepare(id, FirmwareDevice.Glasses, force = true)
        runCurrent()
        assertEquals(listOf(CheckId.Battery), assertIs<FirmwareState.Blocked>(r.feature.state.value).checks.filter { it.blocking }.map { it.id })
    }

    @Test
    fun theChecksRunAgainWhenTheUserConfirms() = runTest {
        val sessions = mutableListOf<String>()
        val r = rig(active = { sessions.toList() })
        val id = imported(r)
        r.feature.prepare(id, FirmwareDevice.Glasses)
        runCurrent()
        assertIs<FirmwareState.AwaitingConfirmation>(r.feature.state.value)
        sessions += "navigate"
        r.feature.confirm()
        runCurrent()
        assertIs<FirmwareState.Blocked>(r.feature.state.value)
        assertEquals(0, r.ota.requests.size)
    }

    @Test
    fun aResumableFailureResumesAfterNewChecksAndConfirmation() = runTest {
        val r = rig()
        val id = imported(r)
        r.ota.script = { req ->
            if (req.resumeFrom == 0L) listOf(OtaProgress.Transferring(2048, 4096), OtaProgress.Failed(OtaFailure.NoReply, "silence", 2048))
            else listOf(OtaProgress.Transferring(4096, 4096), OtaProgress.Done("2.4.2.10"))
        }
        r.feature.prepare(id, FirmwareDevice.Glasses)
        runCurrent()
        r.feature.confirm()
        runCurrent()
        val failed = assertIs<FirmwareState.Failed>(r.feature.state.value)
        assertEquals(2048L, failed.resumeAt)
        assertEquals("the glasses stopped answering", failed.reason, "plain words; the code goes to the log")
        assertTrue(r.logs.any { "NoReply" in it && "silence" in it }, "${r.logs}")

        r.feature.resume()
        runCurrent()
        assertEquals(2048L, assertIs<FirmwareState.AwaitingConfirmation>(r.feature.state.value).plan.resumeFrom)
        r.feature.confirm()
        runCurrent()
        assertIs<FirmwareState.Done>(r.feature.state.value)
        assertEquals(listOf(0L, 2048L), r.ota.requests.map { it.resumeFrom })
    }

    @Test
    fun abortKeepsTheLastAcknowledgedOffset() = runTest {
        val r = rig()
        val id = imported(r)
        r.ota.script = { listOf(OtaProgress.Step(OtaStep.Transfer), OtaProgress.Transferring(1024, 4096)) }
        r.ota.hang = true
        r.feature.prepare(id, FirmwareDevice.Glasses)
        runCurrent()
        r.feature.confirm()
        runCurrent()
        val flashing = assertIs<FirmwareState.Flashing>(r.feature.state.value)
        assertEquals(FlashStage.Transferring to 1024L, flashing.stage to flashing.done)
        assertEquals(true, r.feature.flashing.value)
        // Other commands wait for the flash to end.
        r.feature.prepare(id, FirmwareDevice.Glasses)
        runCurrent()
        assertIs<FirmwareState.Flashing>(r.feature.state.value)

        r.feature.abort()
        runCurrent()
        assertEquals(1024L, assertIs<FirmwareState.Aborted>(r.feature.state.value).resumeAt)
        assertEquals(false, r.feature.flashing.value)
    }

    @Test
    fun theRingFlashesThroughItsDfuEngineWhereThereIsOne() = runTest {
        val none = rig(ring = FakeRing(RingStatus(link = LinkState.Ready, battery = 80)))
        val zip = imported(none, "r1.zip")
        none.feature.prepare(zip, FirmwareDevice.Ring)
        runCurrent()
        assertTrue("D22" in assertIs<FirmwareState.Unavailable>(none.feature.state.value).reason)

        val dfu = FakeDfu()
        val r = rig(ring = FakeRing(RingStatus(link = LinkState.Ready, battery = 80)), dfu = dfu)
        val id = imported(r, "r1.zip")
        r.feature.prepare(id, FirmwareDevice.Ring)
        runCurrent()
        assertIs<FirmwareState.AwaitingConfirmation>(r.feature.state.value)
        r.feature.confirm()
        runCurrent()
        assertIs<FirmwareState.Done>(r.feature.state.value)
        assertEquals(1, dfu.installs)
    }

    @Test
    fun aRingLeftInItsBootloaderIsReportedAndCanBeUpdatedAgain() = runTest {
        val dfu = FakeDfu()
        dfu.script = { n ->
            if (n == 1) {
                listOf(
                    RingDfuProgress.Starting, RingDfuProgress.EnablingBootloader, RingDfuProgress.Transferring(1, 1, 30),
                    RingDfuProgress.Failed(RingDfuFailure.LinkLost, 4096, "GATT ERROR 0x85"),
                )
            } else {
                listOf(RingDfuProgress.Starting, RingDfuProgress.Transferring(1, 1, 100), RingDfuProgress.Done)
            }
        }
        val ring = FakeRing(RingStatus(link = LinkState.Ready, battery = 80))
        val r = rig(ring = ring, dfu = dfu)
        val id = imported(r, "r1.zip")
        r.feature.prepare(id, FirmwareDevice.Ring)
        runCurrent()
        r.feature.confirm()
        runCurrent()
        val failed = assertIs<FirmwareState.Failed>(r.feature.state.value)
        assertTrue(failed.ringInBootloader)
        assertEquals("the connection to the ring dropped", failed.reason)
        assertTrue(r.logs.any { "4096" in it && "GATT ERROR" in it }, "the code is logged: ${r.logs}")

        // In its bootloader the ring cannot connect or report its battery; that must not block the way out.
        ring.status.value = RingStatus(link = LinkState.Connecting)
        r.feature.resume()
        runCurrent()
        assertIs<FirmwareState.AwaitingConfirmation>(r.feature.state.value, "${r.feature.state.value}")
        r.feature.confirm()
        runCurrent()
        assertIs<FirmwareState.Done>(r.feature.state.value)

        // Recovered: the usual checks apply again.
        r.feature.prepare(id, FirmwareDevice.Ring)
        runCurrent()
        assertIs<FirmwareState.Blocked>(r.feature.state.value)
    }

    @Test
    fun aRingUpdateStoppedBeforeTheBootloaderLeavesTheRingAsItWas() = runTest {
        val dfu = FakeDfu()
        dfu.script = { listOf(RingDfuProgress.Starting, RingDfuProgress.Failed(RingDfuFailure.DeviceNotFound, null, "scan timeout")) }
        val r = rig(ring = FakeRing(RingStatus(link = LinkState.Ready, battery = 80)), dfu = dfu)
        val id = imported(r, "r1.zip")
        r.feature.prepare(id, FirmwareDevice.Ring)
        runCurrent()
        r.feature.confirm()
        runCurrent()
        val failed = assertIs<FirmwareState.Failed>(r.feature.state.value)
        assertFalse(failed.ringInBootloader)
        assertTrue("wake it" in failed.reason, failed.reason)
    }

    @Test
    fun importErrorsAreShown() = runTest {
        val r = rig()
        r.packages.refuse = true
        r.feature.importPackage("g2.bin", ByteArray(10))
        runCurrent()
        assertEquals("disk full", assertIs<FirmwareState.ImportFailed>(r.feature.state.value).reason)
    }
}
