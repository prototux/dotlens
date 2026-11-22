package net.prototux.nothingeven.core.features.firmware

import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.RingStatus
import net.prototux.nothingeven.core.device.firmware.FirmwareDevice
import net.prototux.nothingeven.core.device.firmware.FlashTarget
import net.prototux.nothingeven.core.device.firmware.PackageFormat
import net.prototux.nothingeven.core.device.firmware.PackageInfo
import net.prototux.nothingeven.core.link.LinkState

/** [Fail] and [Unknown] block a flash; [NotReported] is a check the device cannot answer; [Overridden] was forced. */
enum class Verdict { Pass, Fail, Unknown, NotReported, Overridden }

enum class CheckId { Connected, Package, Battery, SameFirmware, Version, LinkQuality, OtherFeatures, InCase }

data class SafetyCheck(val id: CheckId, val verdict: Verdict, val detail: String) {
    val blocking: Boolean get() = verdict == Verdict.Fail || verdict == Verdict.Unknown
}

/**
 * What must hold before a flash (PLAN §5 P7): the device connected, a package for it, battery at
 * [MIN_BATTERY] % or charging, the same release on both lenses, no downgrade unless forced, a good link, no other
 * feature busy, and the glasses in their case when they report it. Pure functions of the state passed in.
 */
object SafetyChecks {
    const val MIN_BATTERY = 50

    fun glasses(
        status: GlassesStatus,
        info: PackageInfo,
        target: FlashTarget,
        force: Boolean,
        activeSessions: List<String>,
        link: LinkQuality,
    ): List<SafetyCheck> = listOf(
        lensesConnected(status),
        glassesPackage(info, target),
        lensBattery(status),
        sameFirmware(status),
        glassesVersion(info, status, force),
        SafetyCheck(CheckId.LinkQuality, link.verdict, link.detail),
        otherFeatures(activeSessions),
        inCase(status),
    )

    /**
     * [inBootloader]: an interrupted update left the ring in its update mode, where it cannot connect as a ring or
     * report its battery; running the update again is the way out, so neither blocks it.
     */
    fun ring(status: RingStatus, info: PackageInfo, activeSessions: List<String>, inBootloader: Boolean = false): List<SafetyCheck> = listOf(
        when {
            inBootloader -> pass(CheckId.Connected, "the ring is waiting in its update mode for the update to be run again")
            status.link == LinkState.Ready -> pass(CheckId.Connected, "ring connected")
            else -> fail(CheckId.Connected, "the ring is not connected")
        },
        ringPackage(info),
        if (inBootloader) {
            SafetyCheck(CheckId.Battery, Verdict.NotReported, "the ring cannot report its battery in update mode; keep it on its charger")
        } else {
            ringBattery(status)
        },
        // Not comparable yet: the ring reports text, the package an integer fw_version (EvenPackageInspector).
        SafetyCheck(
            CheckId.Version, Verdict.NotReported,
            "the ring runs ${status.firmware ?: "a version it has not reported"}, the package says ${info.version ?: "no version"}; " +
                "the two are not comparable yet",
        ),
        otherFeatures(activeSessions),
    )

    private fun lensesConnected(s: GlassesStatus): SafetyCheck {
        val down = Lens.entries.filter { s.links[it] != LinkState.Ready && s.links[it] != LinkState.Probing }
        return if (down.isEmpty()) pass(CheckId.Connected, "both lenses connected")
        else fail(CheckId.Connected, "not connected: ${down.joinToString { it.label() }} lens")
    }

    private fun glassesPackage(info: PackageInfo, target: FlashTarget): SafetyCheck = when {
        info.device != FirmwareDevice.Glasses -> fail(CheckId.Package, "not a glasses package (${words(info.format)})")
        target == FlashTarget.Hardware && info.format == PackageFormat.SimulatedG2Ota ->
            fail(CheckId.Package, "a simulator image cannot go to real glasses")
        // C16: Even's image header is not decoded until an official update has been recorded.
        target == FlashTarget.Hardware && !info.headerDecoded ->
            fail(CheckId.Package, "this app cannot read Even's update files yet, so it does not send them to real glasses")
        // The simulator judges the file itself: it reads only its own test images and refuses Even's at the start.
        target == FlashTarget.Simulator && info.format == PackageFormat.G2Ota && !info.headerDecoded ->
            pass(CheckId.Package, "an Even update file; the simulator only reads its own test files, so it will refuse this one at the start")
        target == FlashTarget.Simulator -> pass(CheckId.Package, "${words(info.format)}, sent to the simulator")
        else -> pass(CheckId.Package, words(info.format))
    }

    /**
     * The G2 reports one battery level per device-info reply, attributed to the lens that sent it (only the right
     * lens answers), so the left lens's own level is usually missing. A missing level is named, not blocking.
     */
    private fun lensBattery(s: GlassesStatus): SafetyCheck {
        if (s.charging == true) return pass(CheckId.Battery, "charging")
        if (s.battery.isEmpty()) return SafetyCheck(CheckId.Battery, Verdict.Unknown, "the glasses have not reported their battery yet")
        val low = s.battery.filterValues { it < MIN_BATTERY }
        if (low.isNotEmpty()) {
            return fail(CheckId.Battery, "battery ${low.entries.joinToString { "${it.key.label()} ${it.value} %" }}: needs $MIN_BATTERY % or the charger")
        }
        val missing = Lens.entries.filter { it !in s.battery }
        val levels = s.battery.entries.joinToString { "${it.key.label()} ${it.value} %" }
        return pass(CheckId.Battery, levels + if (missing.isEmpty()) "" else " (no level of its own from the ${missing.joinToString { it.label() }} lens)")
    }

    private fun sameFirmware(s: GlassesStatus): SafetyCheck {
        val left = FirmwareVersion.parse(s.firmware[Lens.Left])
        val right = FirmwareVersion.parse(s.firmware[Lens.Right])
        if (left == null || right == null) return SafetyCheck(CheckId.SameFirmware, Verdict.Unknown, "the firmware of both lenses is not known yet")
        return if (left.compareRelease(right) == 0) pass(CheckId.SameFirmware, "both lenses on ${left.release.joinToString(".")} ($left / $right)")
        else fail(CheckId.SameFirmware, "the lenses run different releases ($left / $right)")
    }

    private fun glassesVersion(info: PackageInfo, s: GlassesStatus, force: Boolean): SafetyCheck {
        val pkg = FirmwareVersion.parse(info.version)
            ?: return forcible(force, "the package states no version, so a downgrade cannot be ruled out")
        val installed = Lens.entries.mapNotNull { FirmwareVersion.parse(s.firmware[it]) }.minWithOrNull { a, b -> a.compareRelease(b) }
            ?: return forcible(force, "the installed version is not known yet")
        val cmp = pkg.compareRelease(installed)
        return when {
            cmp < 0 -> forcible(force, "$pkg is older than the installed $installed")
            cmp == 0 -> pass(CheckId.Version, "$pkg: the installed release again")
            else -> pass(CheckId.Version, "$installed to $pkg")
        }
    }

    private fun forcible(force: Boolean, why: String) =
        if (force) SafetyCheck(CheckId.Version, Verdict.Overridden, "$why; forced") else fail(CheckId.Version, "$why; force to flash anyway")

    private fun otherFeatures(active: List<String>) =
        if (active.isEmpty()) pass(CheckId.OtherFeatures, "nothing else is running")
        else fail(CheckId.OtherFeatures, "stop first: ${active.joinToString()}")

    private fun inCase(s: GlassesStatus) = when (s.inCase) {
        null -> SafetyCheck(CheckId.InCase, Verdict.NotReported, "the glasses do not report whether they are in their case")
        true -> pass(CheckId.InCase, "in the case")
        false -> fail(CheckId.InCase, "put the glasses in their charging case")
    }

    private fun ringPackage(info: PackageInfo) = when {
        info.device != FirmwareDevice.Ring || info.format != PackageFormat.NordicDfuZip -> fail(CheckId.Package, "not a ring update package (${words(info.format)})")
        else -> pass(CheckId.Package, "Nordic DFU package")
    }

    private fun ringBattery(s: RingStatus): SafetyCheck {
        if (s.charging == true) return pass(CheckId.Battery, "charging")
        val level = s.battery ?: return SafetyCheck(CheckId.Battery, Verdict.Unknown, "the ring has not reported its battery yet")
        return if (level >= MIN_BATTERY) pass(CheckId.Battery, "$level %") else fail(CheckId.Battery, "$level %: needs $MIN_BATTERY % or the charger")
    }

    /** The package format in the screen's words. */
    private fun words(format: PackageFormat): String = when (format) {
        PackageFormat.G2Ota -> "a glasses update image"
        PackageFormat.SimulatedG2Ota -> "a simulator image"
        PackageFormat.NordicDfuZip -> "a ring update package"
        PackageFormat.Unknown -> "an unknown file"
    }

    private fun pass(id: CheckId, detail: String) = SafetyCheck(id, Verdict.Pass, detail)

    private fun fail(id: CheckId, detail: String) = SafetyCheck(id, Verdict.Fail, detail)

    private fun Lens.label() = name.lowercase()
}
