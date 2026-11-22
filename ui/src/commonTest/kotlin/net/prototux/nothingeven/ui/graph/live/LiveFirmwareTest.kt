package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.data.firmware.FirmwarePackages
import net.prototux.nothingeven.core.data.firmware.StoredPackage
import net.prototux.nothingeven.core.device.Capabilities
import net.prototux.nothingeven.core.device.DfuEngine
import net.prototux.nothingeven.core.device.FirmwareImage
import net.prototux.nothingeven.core.device.GlassesDriver
import net.prototux.nothingeven.core.device.GlassesEvent
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.HealthRecord
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.OpenResult
import net.prototux.nothingeven.core.device.Port
import net.prototux.nothingeven.core.device.PortKey
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.RingDriver
import net.prototux.nothingeven.core.device.RingStatus
import net.prototux.nothingeven.core.device.SurfaceSpec
import net.prototux.nothingeven.core.device.firmware.FirmwareDevice
import net.prototux.nothingeven.core.device.firmware.FirmwareFile
import net.prototux.nothingeven.core.device.firmware.FirmwareInspector
import net.prototux.nothingeven.core.device.firmware.FlashTarget
import net.prototux.nothingeven.core.device.firmware.OtaPort
import net.prototux.nothingeven.core.device.firmware.OtaProgress
import net.prototux.nothingeven.core.device.firmware.OtaRequest
import net.prototux.nothingeven.core.device.firmware.OtaStep
import net.prototux.nothingeven.core.device.firmware.PackageFormat
import net.prototux.nothingeven.core.device.firmware.PackageInfo
import net.prototux.nothingeven.core.device.firmware.RealFlash
import net.prototux.nothingeven.core.device.firmware.RealFlashAuthorization
import net.prototux.nothingeven.core.device.firmware.RingDfuEngine
import net.prototux.nothingeven.core.device.firmware.RingDfuProgress
import net.prototux.nothingeven.core.features.firmware.LinkQuality
import net.prototux.nothingeven.core.features.firmware.Verdict
import net.prototux.nothingeven.core.link.LinkId
import net.prototux.nothingeven.core.link.LinkMetric
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.core.providers.firmware.DeviceOtaInfo
import net.prototux.nothingeven.core.providers.firmware.DownloadedFirmware
import net.prototux.nothingeven.core.providers.firmware.SignCheck
import net.prototux.nothingeven.ui.graph.AppSessions
import net.prototux.nothingeven.ui.graph.DownloadEvent
import net.prototux.nothingeven.ui.graph.EVEN_FIRMWARE_HOSTS
import net.prototux.nothingeven.ui.graph.EvenRelease
import net.prototux.nothingeven.ui.graph.EvenServersApproval
import net.prototux.nothingeven.ui.graph.FirmwareTarget
import net.prototux.nothingeven.ui.graph.FlashEvent
import net.prototux.nothingeven.ui.graph.FlashStep
import net.prototux.nothingeven.ui.graph.Loaded
import net.prototux.nothingeven.ui.graph.PackageSource
import net.prototux.nothingeven.ui.graph.RealFlashConsent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/** The firmware screen's live backend: rehearsals run on the rig only, and the real path never reaches a driver. */
class LiveFirmwareTest {
    @Test
    fun aRealFlashIsRefusedWithThePlainNoticeAndTouchesNoDevice() = runTest {
        val live = FakeGlasses(FlashTarget.Hardware)
        var rigs = 0
        val backend = backend(live, flag = true) { rigs++; error("no rig for a real flash") }
        val pkg = backend.packages.first { it.isNotEmpty() }.single()

        val events = backend.flash(pkg, RealFlashConsent(pkg.id, "update glasses to 2.4.2.10 1234")).toList()

        val failed = assertIs<FlashEvent.Failed>(events.single())
        assertTrue(RealFlash.NOTICE in failed.detail, failed.detail)
        assertTrue("disabled in this build" in failed.detail, failed.detail)
        assertEquals(0, live.otaLookups, "the live driver's OTA port is never asked for")
        assertEquals(0, live.ota.installs)
        assertEquals(0, rigs)
        assertEquals(false, backend.realFlashEnabled, "the build switch keeps it off whatever the config says")
    }

    @Test
    fun aRehearsalRunsTheWholeUpdateOnTheRigAndNotOnTheLiveGlasses() = runTest {
        val live = FakeGlasses(FlashTarget.Hardware)
        val sim = FakeGlasses(FlashTarget.Simulator)
        var closed = false
        val backend = backend(live, flag = false) { metrics ->
            RehearsalRig(sim, FakeRing(), FakeRingDfu(), connect = {
                repeat(3) { metrics(LinkMetric.AckLatency(LinkId("right"), 80.milliseconds)) }
                true
            }, close = { closed = true })
        }
        val pkg = backend.packages.first { it.isNotEmpty() }.single()

        val events = backend.rehearse(pkg).toList()

        assertEquals(FlashEvent.Step(FlashStep.Done), events.last(), "$events")
        assertTrue(FlashEvent.Sending(IMAGE.size.toLong(), IMAGE.size.toLong()) in events, "$events")
        assertEquals(1, sim.ota.installs)
        assertEquals(0, live.otaLookups + live.ota.installs, "the live glasses are not touched")
        assertTrue(closed, "the rig is stopped after the run")
    }

    @Test
    fun theChecksAreTheLiveDevicesAndAnUndecodedTargetIsNotPassed() = runTest {
        val backend = backend(FakeGlasses(FlashTarget.Hardware), flag = false) { error("unused") }
        val pkg = backend.packages.first { it.isNotEmpty() }.single()
        assertEquals(FirmwareTarget.Glasses, pkg.target)
        assertEquals("2.4.2.10", pkg.version)

        val checks = backend.checks(pkg).first()

        // A simulator image on real glasses fails the package check; nothing reported stays unknown, never passed.
        assertEquals(net.prototux.nothingeven.ui.graph.CheckState.Failed, checks.first { it.label == "Package" }.state)
        assertEquals(net.prototux.nothingeven.ui.graph.CheckState.Unknown, checks.first { it.label == "Glasses in their case" }.state)
    }

    @Test
    fun aDownloadEvenGaveNoHashForCarriesAWarningAndNoPickerMeansNoImport() = runTest {
        val unchecked = DownloadedFirmware(
            StoredPackage(ID, "g2-2.4.2.10.bin", IMAGE.size.toLong(), Instant.fromEpochSeconds(0)), FirmwareDevice.Glasses,
            "2.4.2.10", sign = SignCheck.Skipped("Even gave no hash for the file"), info = DeviceOtaInfo(version = "2.4.2.10"),
        )
        val backend = backend(FakeGlasses(FlashTarget.Hardware), flag = false, even = OneDownload(unchecked)) { error("unused") }
        assertTrue(backend.packages.first { it.isNotEmpty() }.single().warnings.isEmpty(), "an imported file has no warning")

        val done = assertIs<DownloadEvent.Done>(backend.download(EvenRelease(FirmwareTarget.Glasses, "2.4.2.10", latest = true), approval).toList().last())

        assertEquals(PackageSource.Downloaded, done.pkg.source)
        assertEquals(listOf("Not checked against Even's hash (Even gave no hash for the file); only its size was"), done.pkg.warnings)
        assertEquals("Importing a file is not available on this device yet", backend.importUnavailable)
        assertEquals(null, backend.evenUnavailable(), "the source says the check can run")
    }

    private val approval = EvenServersApproval(EVEN_FIRMWARE_HOSTS)

    /** Even's servers as far as [LiveFirmware] sees them: one release, downloaded as [result]. */
    private class OneDownload(private val result: DownloadedFirmware) : EvenFirmwareSource {
        override suspend fun unavailable(): String? = null
        override suspend fun check(target: FirmwareTarget, approval: EvenServersApproval) = Loaded.Ok(emptyList<EvenRelease>())
        override suspend fun download(release: EvenRelease, approval: EvenServersApproval) = Loaded.Ok(result)
    }

    private fun kotlinx.coroutines.test.TestScope.backend(
        live: FakeGlasses,
        flag: Boolean,
        even: EvenFirmwareSource? = null,
        rig: (metrics: (LinkMetric) -> Unit) -> RehearsalRig,
    ) = LiveFirmware(
        store = OnePackage(),
        inspector = SimImageInspector,
        session = MutableStateFlow(GlassesSession(live)),
        activeSessions = { emptyList() },
        linkQuality = { LinkQuality(Verdict.Pass, "fine") },
        realFlashFlag = { flag },
        pickAndStore = null,
        rig = rig,
        even = even,
        ringUpdates = false,
        scope = backgroundScope,
    )

    private class OnePackage : FirmwarePackages {
        private val stored = StoredPackage(ID, "g2-2.4.2.10.bin", IMAGE.size.toLong(), Instant.fromEpochSeconds(0))

        override suspend fun add(name: String, bytes: ByteArray) = stored
        override suspend fun list() = listOf(stored)
        override suspend fun read(id: String) = FirmwareFile(stored.name, IMAGE, ID, 0, null).takeIf { id == ID }
        override suspend fun delete(id: String) = Unit
    }

    private object SimImageInspector : FirmwareInspector {
        override fun inspect(file: FirmwareFile) = PackageInfo(
            file.name, file.sha256, file.crc32, file.bytes.size.toLong(), PackageFormat.SimulatedG2Ota, FirmwareDevice.Glasses,
            model = "G2", version = "2.4.2.10",
        )
    }

    private class FakeOta(override val target: FlashTarget) : OtaPort {
        var installs = 0

        override fun install(request: OtaRequest, authorization: RealFlashAuthorization?): Flow<OtaProgress> = flow {
            installs++
            val total = request.image.bytes.size.toLong()
            // Paced like a device, so the screen's state flow sees every step.
            for (p in listOf(OtaStep.Start, OtaStep.Information, OtaStep.Transfer).map { OtaProgress.Step(it) } + OtaProgress.Transferring(total, total) +
                OtaProgress.Step(OtaStep.ResultCheck) + OtaProgress.Done(request.image.version)) {
                emit(p)
                delay(10.milliseconds)
            }
        }
    }

    private class FakeGlasses(target: FlashTarget) : GlassesDriver {
        val ota = FakeOta(target)
        var otaLookups = 0
        override val model = GlassesModel.G2
        override val caps = MutableStateFlow(Capabilities(GlassesModel.G2, ports = setOf(OtaPort)))
        override val status = MutableStateFlow(
            GlassesStatus(
                links = Lens.entries.associateWith { LinkState.Ready },
                battery = mapOf(Lens.Right to 90),
                firmware = mapOf(Lens.Left to "2.2.2.202", Lens.Right to "2.2.2.203"),
            ),
        )
        override val events = MutableSharedFlow<GlassesEvent>()

        override suspend fun run() = awaitCancellation()

        @Suppress("UNCHECKED_CAST")
        override fun <P : Port> port(key: PortKey<P>): P? = if (key == OtaPort) (ota as P).also { otaLookups++ } else null

        override suspend fun openSurface(spec: SurfaceSpec): OpenResult = OpenResult.Failed(PortResult.Unsupported)
    }

    private class FakeRing : RingDriver {
        override val status = MutableStateFlow(RingStatus())
        override val health: Flow<HealthRecord> = emptyFlow()
        override suspend fun run() = awaitCancellation()
        override suspend fun registerWith(glasses: GlassesDriver) = PortResult.Unsupported
        override fun dfu(): DfuEngine? = null
    }

    private class FakeRingDfu : RingDfuEngine {
        override val target = FlashTarget.Simulator
        override fun install(image: FirmwareImage, authorization: RealFlashAuthorization?): Flow<RingDfuProgress> = flowOf(RingDfuProgress.Done)
    }

    private companion object {
        const val ID = "ab12"
        val IMAGE = ByteArray(2048) { 1 }
    }
}
