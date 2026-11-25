package net.prototux.nothingeven.core.features.firmware

import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.RingStatus
import net.prototux.nothingeven.core.device.firmware.FirmwareDevice
import net.prototux.nothingeven.core.device.firmware.FlashTarget
import net.prototux.nothingeven.core.device.firmware.PackageFormat
import net.prototux.nothingeven.core.device.firmware.PackageInfo
import net.prototux.nothingeven.core.link.LinkMetric
import net.prototux.nothingeven.core.link.LinkId
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.core.link.RecoveryCause
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class SafetyChecksTest {
    private val good = GlassesStatus(
        links = mapOf(Lens.Left to LinkState.Ready, Lens.Right to LinkState.Probing),
        battery = mapOf(Lens.Right to 80),
        firmware = mapOf(Lens.Left to "2.2.2.202", Lens.Right to "2.2.2.208"),
    )
    private val simImage = PackageInfo("g2.bin", "x", 0, 10, PackageFormat.SimulatedG2Ota, FirmwareDevice.Glasses, "G2", "2.4.2.10")
    private val linkOk = LinkQuality(Verdict.Pass, "fine")

    private fun glasses(
        status: GlassesStatus = good,
        info: PackageInfo = simImage,
        target: FlashTarget = FlashTarget.Simulator,
        force: Boolean = false,
        active: List<String> = emptyList(),
        link: LinkQuality = linkOk,
    ) = SafetyChecks.glasses(status, info, target, force, active, link).associateBy { it.id }

    @Test
    fun aReadyPairPassesEveryCheckAndTheCaseIsNotReported() {
        val checks = glasses()
        assertEquals(CheckId.entries.toSet(), checks.keys)
        assertTrue(checks.values.none { it.blocking }, "${checks.values}")
        assertEquals(Verdict.NotReported, checks.getValue(CheckId.InCase).verdict)
        assertTrue("left" in checks.getValue(CheckId.Battery).detail, "a missing level is named")
    }

    @Test
    fun batteryNeedsHalfOrTheCharger() {
        val low = good.copy(battery = mapOf(Lens.Left to 49, Lens.Right to 90))
        assertEquals(Verdict.Fail, glasses(low).getValue(CheckId.Battery).verdict)
        assertEquals(Verdict.Pass, glasses(low.copy(charging = true)).getValue(CheckId.Battery).verdict)
        assertEquals(Verdict.Unknown, glasses(good.copy(battery = emptyMap())).getValue(CheckId.Battery).verdict)
        assertEquals(Verdict.Pass, glasses(good.copy(battery = mapOf(Lens.Left to 50, Lens.Right to 50))).getValue(CheckId.Battery).verdict)
    }

    @Test
    fun theLensesMustRunTheSameRelease() {
        val mixed = good.copy(firmware = mapOf(Lens.Left to "2.2.2.202", Lens.Right to "2.2.6.10"))
        assertEquals(Verdict.Fail, glasses(mixed).getValue(CheckId.SameFirmware).verdict)
        assertEquals(Verdict.Unknown, glasses(good.copy(firmware = mapOf(Lens.Right to "2.2.2.208"))).getValue(CheckId.SameFirmware).verdict)
    }

    @Test
    fun aDowngradeOrAnUnknownVersionNeedsForce() {
        val old = simImage.copy(version = "2.0.7.16")
        assertEquals(Verdict.Fail, glasses(info = old).getValue(CheckId.Version).verdict)
        assertEquals(Verdict.Overridden, glasses(info = old, force = true).getValue(CheckId.Version).verdict)
        assertFalse(glasses(info = old, force = true).getValue(CheckId.Version).blocking)
        assertEquals(Verdict.Fail, glasses(info = simImage.copy(version = null)).getValue(CheckId.Version).verdict)
        // The same release with another per-lens build number is a re-flash, not a downgrade.
        assertEquals(Verdict.Pass, glasses(info = simImage.copy(version = "2.2.2.100")).getValue(CheckId.Version).verdict)
    }

    @Test
    fun realGlassesRefuseSimulatorImagesAndUndecodedHeaders() {
        assertEquals(Verdict.Fail, glasses(target = FlashTarget.Hardware).getValue(CheckId.Package).verdict)
        val even = simImage.copy(format = PackageFormat.G2Ota, headerDecoded = false)
        val onGlasses = glasses(info = even, target = FlashTarget.Hardware).getValue(CheckId.Package)
        assertEquals(Verdict.Fail, onGlasses.verdict)
        assertTrue("Even's update files" in onGlasses.detail, onGlasses.detail)
        val onSim = glasses(info = even).getValue(CheckId.Package)
        assertEquals(Verdict.Pass, onSim.verdict, "the simulator judges the header itself")
        assertTrue("refuse this one" in onSim.detail, onSim.detail)
        assertTrue("sent to the simulator" in glasses().getValue(CheckId.Package).detail, "our own test image")
        // Plain words only: no capture names, protocol codes or format jargon.
        listOf(onGlasses, onSim).forEach { c -> listOf("C16", "header", "OTA", "_").forEach { assertFalse(it in c.detail, "$it in ${c.detail}") } }
        val ringZip = simImage.copy(format = PackageFormat.NordicDfuZip, device = FirmwareDevice.Ring)
        assertEquals(Verdict.Fail, glasses(info = ringZip).getValue(CheckId.Package).verdict)
    }

    @Test
    fun linksCaseAndOtherFeaturesBlock() {
        val down = good.copy(links = mapOf(Lens.Left to LinkState.Ready))
        assertEquals(Verdict.Fail, glasses(down).getValue(CheckId.Connected).verdict)
        assertEquals(Verdict.Fail, glasses(good.copy(inCase = false)).getValue(CheckId.InCase).verdict)
        assertEquals(Verdict.Pass, glasses(good.copy(inCase = true)).getValue(CheckId.InCase).verdict)
        assertTrue("navigate" in glasses(active = listOf("navigate")).getValue(CheckId.OtherFeatures).detail)
        assertTrue(glasses(link = LinkQuality(Verdict.Unknown, "no data")).getValue(CheckId.LinkQuality).blocking)
    }

    @Test
    fun theRingNeedsItsLinkBatteryAndADfuPackage() {
        val zip = PackageInfo("r1.zip", "x", 0, 10, PackageFormat.NordicDfuZip, FirmwareDevice.Ring, version = "14", headerDecoded = true)
        val ok = RingStatus(link = LinkState.Ready, battery = 70, firmware = "2.2.0.0014")
        assertTrue(SafetyChecks.ring(ok, zip, emptyList()).none { it.blocking })
        val checks = SafetyChecks.ring(RingStatus(link = LinkState.Idle, battery = 20), simImage, listOf("conversate")).associateBy { it.id }
        assertEquals(setOf(CheckId.Connected, CheckId.Package, CheckId.Battery, CheckId.OtherFeatures), checks.values.filter { it.blocking }.map { it.id }.toSet())
        assertEquals(Verdict.NotReported, checks.getValue(CheckId.Version).verdict)
    }

    @Test
    fun aRingLeftInItsUpdateModeCanBeUpdatedAgain() {
        val zip = PackageInfo("r1.zip", "x", 0, 10, PackageFormat.NordicDfuZip, FirmwareDevice.Ring, version = "14", headerDecoded = true)
        val away = RingStatus(link = LinkState.Connecting)
        val normal = SafetyChecks.ring(away, zip, emptyList()).associateBy { it.id }
        assertTrue(normal.getValue(CheckId.Connected).blocking)
        assertTrue(normal.getValue(CheckId.Battery).blocking)
        val again = SafetyChecks.ring(away, zip, emptyList(), inBootloader = true)
        assertTrue(again.none { it.blocking }, "$again")
        assertTrue("update mode" in again.single { it.id == CheckId.Connected }.detail)
        assertTrue(SafetyChecks.ring(away, zip, listOf("conversate"), inBootloader = true).any { it.blocking }, "other apps still block")
    }

    @Test
    fun versionsCompareByRelease() {
        val v = FirmwareVersion.parse(" 2.2.2.208 ")!!
        assertEquals(listOf(2, 2, 2), v.release)
        assertEquals(0, v.compareRelease(FirmwareVersion.parse("2.2.2.202")!!))
        assertTrue(v.compareRelease(FirmwareVersion.parse("2.4")!!) < 0)
        assertNull(FirmwareVersion.parse("2.x.1"))
        assertNull(FirmwareVersion.parse(""))
        assertNull(FirmwareVersion.parse("1.2.3.4.5.6.7"))
    }

    @Test
    fun linkQualityComesFromRecentMetrics() {
        val time = TestTimeSource()
        val monitor = LinkQualityMonitor(time)
        assertEquals(Verdict.Unknown, monitor.assess().verdict)
        repeat(5) { monitor.record(LinkMetric.AckLatency(LinkId("right"), 80.milliseconds)) }
        assertEquals(Verdict.Pass, monitor.assess().verdict)
        monitor.record(LinkMetric.Recovery(LinkId("right"), RecoveryCause.ProbeFailed))
        assertEquals(Verdict.Fail, monitor.assess().verdict)
        time += 3.minutes
        repeat(3) { monitor.record(LinkMetric.AckLatency(LinkId("left"), 2.seconds)) }
        assertEquals(Verdict.Fail, monitor.assess().verdict, "slow acks")
        time += 3.minutes
        assertEquals(Verdict.Unknown, monitor.assess().verdict, "everything aged out")
    }
}
