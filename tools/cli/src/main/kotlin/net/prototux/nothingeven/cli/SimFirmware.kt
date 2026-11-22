package net.prototux.nothingeven.cli

import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.nothingeven.core.data.firmware.FileFirmwarePackages
import net.prototux.nothingeven.core.device.FirmwareImage
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.device.PairingStore
import net.prototux.nothingeven.core.device.UnknownFrame
import net.prototux.nothingeven.core.device.UnknownLog
import net.prototux.nothingeven.core.device.firmware.FirmwareDevice
import net.prototux.nothingeven.core.device.firmware.FlashTarget
import net.prototux.nothingeven.core.device.firmware.OtaPort
import net.prototux.nothingeven.core.device.firmware.OtaProgress
import net.prototux.nothingeven.core.device.firmware.OtaRequest
import net.prototux.nothingeven.core.device.firmware.RealFlash
import net.prototux.nothingeven.core.device.firmware.RealFlashDecision
import net.prototux.nothingeven.core.features.firmware.FirmwareDeps
import net.prototux.nothingeven.core.features.firmware.FirmwareFeature
import net.prototux.nothingeven.core.features.firmware.FirmwareState
import net.prototux.nothingeven.core.features.firmware.LinkQualityMonitor
import net.prototux.nothingeven.core.features.firmware.SafetyCheck
import net.prototux.nothingeven.core.link.BleCentral
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.core.sim.GlassesSim
import net.prototux.nothingeven.core.sim.SimWorld
import net.prototux.nothingeven.core.sim.firmware.OtaSimStep
import net.prototux.nothingeven.core.sim.firmware.SimFirmwareRig
import net.prototux.nothingeven.device.g2.G2Driver
import net.prototux.nothingeven.device.g2.G2DriverConfig
import net.prototux.nothingeven.device.g2.firmware.EvenPackageInspector
import net.prototux.nothingeven.device.g2.firmware.SimOtaImage

/**
 * `ne sim-firmware` (PLAN §5 P7, H7 step 1): the firmware feature, the real G2/R1 drivers and the package store
 * against the simulator. Imports a simulator glasses image and a fake Nordic DFU zip from files, runs the safety
 * checks, updates the glasses with one injected failure and a resume, updates the ring, and shows that the
 * real-hardware path refuses before any OTA frame. Exit code 0 when every step had the expected outcome.
 * The OTA byte layout is our placeholder (`OtaWire`), so this proves the flow, not compatibility with real glasses.
 */
class SimFirmware(private val verbose: Boolean) {
    private val start = TimeSource.Monotonic.markNow()
    private var failures = 0

    fun run(): Int = runBlocking {
        val scope = CoroutineScope(coroutineContext + Job(coroutineContext[Job]))
        val dir = Files.createTempDirectory("ne-sim-firmware")
        val packages = FileFirmwarePackages(dir.resolve("packages"), log = ::driverLog)
        val quality = LinkQualityMonitor()
        val rig = SimFirmwareRig(scope, metrics = quality::record, log = ::driverLog)
        val feature = FirmwareFeature(
            FirmwareDeps(
                packages = packages,
                inspector = EvenPackageInspector(),
                glasses = { rig.g2 },
                ring = { rig.r1 },
                ringDfu = { rig.ringDfu },
                linkQuality = quality::assess,
                log = ::say,
            ),
        )
        scope.launch { feature.run() }

        step("simulated glasses and ring connected") { rig.connect() }
        step("import a simulator image and a fake ring package") { import(feature, dir) }
        step("safety checks, nothing sent before the confirmation") { checks(feature, rig) }
        step("glasses update with an injected failure, then resume") { glassesUpdate(feature, rig) }
        step("ring update (Nordic DFU on the simulator)") { ringUpdate(feature, rig) }
        step("the real-hardware path refuses before any frame") { realPathRefuses(scope, FileFirmwarePackages(dir.resolve("hardware"))) }

        rig.close()
        scope.cancel()
        dir.toFile().deleteRecursively()
        println(if (failures == 0) "\nsim-firmware: OK" else "\nsim-firmware: $failures step(s) failed")
        if (failures == 0) 0 else 1
    }

    /** Writes both packages as files, then imports them the way the app does (bytes read from the picked file). */
    private suspend fun import(feature: FirmwareFeature, dir: Path): Boolean {
        val image = dir.resolve("g2-$NEW_VERSION.bin").also { Files.write(it, SimOtaImage.build("G2", NEW_VERSION, ByteArray(IMAGE_SIZE) { (it % 251).toByte() })) }
        val ring = dir.resolve("r1-$RING_FW.zip").also { Files.write(it, nordicZip(RING_FW)) }
        for (file in listOf(image, ring)) feature.importPackage(file.fileName.toString(), Files.readAllBytes(file))
        val list = within { feature.packages.first { it.size == 2 } } ?: return false
        list.forEach { say("  ${it.stored.name}: ${it.info.format}, ${it.info.device}, version ${it.info.version}, sha256 ${it.stored.id.take(12)}") }
        return list.any { it.info.device == FirmwareDevice.Glasses && it.info.version == NEW_VERSION } &&
            list.any { it.info.device == FirmwareDevice.Ring && it.info.version == RING_FW.toString() }
    }

    private suspend fun checks(feature: FirmwareFeature, rig: SimFirmwareRig): Boolean {
        val s = prepare(feature, FirmwareDevice.Glasses) ?: return false
        if (s !is FirmwareState.AwaitingConfirmation) return false.also { say("  unexpected: $s") }
        print(s.checks)
        say("  target ${s.plan.target}, phrase ${s.phrase ?: "none (simulator)"}; OTA sessions so far: ${rig.glasses.ota.view.value.sessions}")
        feature.dismiss()
        return s.plan.target == FlashTarget.Simulator && rig.glasses.ota.view.value.sessions == 0
    }

    private suspend fun glassesUpdate(feature: FirmwareFeature, rig: SimFirmwareRig): Boolean {
        // The glasses answer the fourth chunk with TIMEOUT, a resumable failure.
        rig.glasses.ota.answer(OtaSimStep.Chunk, TIMEOUT_RSP, fromOffset = INJECT_AT)
        val first = prepare(feature, FirmwareDevice.Glasses) as? FirmwareState.AwaitingConfirmation ?: return false
        say("  before: ${rig.g2.status.value.firmware}")
        feature.confirm()
        val failed = end(feature) as? FirmwareState.Failed ?: return false
        say("  failed: ${failed.reason}; resume at ${failed.resumeAt}")
        if (failed.resumeAt != INJECT_AT) return false
        val chunksBefore = rig.glasses.ota.view.value.chunks
        feature.resume()
        val again = within { feature.state.first { it is FirmwareState.AwaitingConfirmation || it is FirmwareState.Blocked || it is FirmwareState.Unavailable } }
        if (again !is FirmwareState.AwaitingConfirmation || again.plan.resumeFrom != INJECT_AT) return false.also { say("  unexpected: $again") }
        feature.confirm()
        if (end(feature) !is FirmwareState.Done) return false
        val resent = rig.glasses.ota.view.value.chunks - chunksBefore
        val total = (first.plan.info.size + CHUNK - 1) / CHUNK
        say("  done; chunks sent after the resume: $resent of $total (${first.plan.info.size} B image)")
        val updated = within(REBOOT_TIMEOUT) { rig.g2.status.first { s -> Lens.entries.all { s.firmware[it] == NEW_VERSION && s.links[it] == LinkState.Ready } } }
        say("  after the restart: ${rig.g2.status.value.firmware}; installed on the sim: ${rig.glasses.ota.view.value.installed}")
        return updated != null && resent < total
    }

    private suspend fun ringUpdate(feature: FirmwareFeature, rig: SimFirmwareRig): Boolean {
        say("  ring before: ${rig.r1.status.value.firmware}")
        val s = prepare(feature, FirmwareDevice.Ring) as? FirmwareState.AwaitingConfirmation ?: return false
        print(s.checks)
        feature.confirm()
        if (end(feature) !is FirmwareState.Done) return false
        val back = within(REBOOT_TIMEOUT) { rig.r1.status.first { it.link == LinkState.Ready && it.firmware == RING_FW.toString() } }
        say("  ring after: ${rig.r1.status.value.firmware}")
        return back != null
    }

    /**
     * The same simulated glasses reached through a radio the driver cannot tell is the simulator: the port's target
     * is real hardware. The feature stops at the disabled notice, the config flag cannot authorize, and the port
     * itself refuses; the glasses see no OTA session.
     */
    private suspend fun realPathRefuses(parent: CoroutineScope, packages: FileFirmwarePackages): Boolean {
        val scope = CoroutineScope(parent.coroutineContext + Job(parent.coroutineContext[Job]))
        val world = SimWorld(scope)
        val glasses = GlassesSim(world)
        val notSim = object : BleCentral by world.central() {}
        val driver = G2Driver(notSim, pairing(glasses), QuietUnknownLog, G2DriverConfig({ Duration.ZERO }, log = ::driverLog))
        scope.launch { driver.run() }
        try {
            within { driver.status.first { s -> Lens.entries.all { s.links[it] == LinkState.Ready } } } ?: return false
            val port = driver.port(OtaPort) ?: return false
            say("  OTA port target: ${port.target}")
            val feature = FirmwareFeature(FirmwareDeps(packages, EvenPackageInspector(), glasses = { driver }, realFlashEnabled = { false }, log = ::say))
            scope.launch { feature.run() }
            val bytes = SimOtaImage.build("G2", NEW_VERSION, ByteArray(CHUNK))
            feature.importPackage("g2.bin", bytes)
            within { feature.packages.first { it.isNotEmpty() } } ?: return false
            val s = prepare(feature, FirmwareDevice.Glasses)
            say("  feature: ${s?.let { it::class.simpleName }}: ${(s as? FirmwareState.RealFlashDisabled)?.notice}")
            val phrase = RealFlash.phrase(FirmwareDevice.Glasses, NEW_VERSION)
            val decision = RealFlash.authorize(configEnabled = false, expected = phrase, typed = phrase)
            say("  authorize with [firmware] real_flash_enabled = false: ${(decision as? RealFlashDecision.Refused)?.reasons}")
            val direct = port.install(OtaRequest(FirmwareImage(NEW_VERSION, bytes), headerDecoded = true), authorization = null).last()
            say("  port.install on real hardware: $direct")
            val view = glasses.ota.view.value
            say("  OTA sessions and chunks the glasses saw: ${view.sessions}, ${view.chunks}")
            return port.target == FlashTarget.Hardware && s is FirmwareState.RealFlashDisabled && decision is RealFlashDecision.Refused &&
                direct is OtaProgress.Failed && view.sessions == 0 && view.chunks == 0
        } finally {
            scope.cancel()
        }
    }

    private suspend fun prepare(feature: FirmwareFeature, device: FirmwareDevice): FirmwareState? {
        val id = feature.packages.value.firstOrNull { it.info.device == device }?.stored?.id ?: return null
        feature.prepare(id, device)
        return within { feature.state.first { it !is FirmwareState.Idle && it !is FirmwareState.Checking && it !is FirmwareState.Done && it !is FirmwareState.Failed } }
    }

    private suspend fun end(feature: FirmwareFeature): FirmwareState? {
        var last: FirmwareState? = null
        return within(FLASH_TIMEOUT) {
            feature.state.first { s ->
                if (s is FirmwareState.Flashing && verbose) say("    ${s.stage} ${s.done ?: ""}/${s.total ?: ""}")
                if (s is FirmwareState.Flashing && s.stage != (last as? FirmwareState.Flashing)?.stage) say("  ${s.stage}")
                last = s
                s is FirmwareState.Done || s is FirmwareState.Failed || s is FirmwareState.Aborted
            }
        }
    }

    private fun print(checks: List<SafetyCheck>) = checks.forEach { say("  %-13s %-11s %s".format(it.id, it.verdict, it.detail)) }

    private suspend fun <T> within(timeout: Duration = STEP_TIMEOUT, block: suspend () -> T): T? = withTimeoutOrNull(timeout) { block() }

    private suspend fun step(name: String, block: suspend () -> Boolean) {
        say("== $name")
        val ok = block()
        if (!ok) failures++
        say("== $name: ${if (ok) "ok" else "FAILED"}")
    }

    private fun driverLog(line: String) {
        if (verbose) say("  $line")
    }

    private fun say(line: String) = println("[%7.3f s] %s".format(start.elapsedNow().inWholeMilliseconds / 1000.0, line))

    private fun pairing(glasses: GlassesSim) = object : PairingStore {
        private val p = Pairing(GlassesModel.G2, mapOf(Lens.Left to glasses.left.addr, Lens.Right to glasses.right.addr), pairedAt = Clock.System.now())

        override suspend fun load(): Pairing = p
        override suspend fun save(pairing: Pairing) = Unit
        override suspend fun clear() = Unit
    }

    private object QuietUnknownLog : UnknownLog {
        override suspend fun record(frame: UnknownFrame) = Unit
    }

    private companion object {
        const val NEW_VERSION = "2.4.2.10"
        const val RING_FW = 15
        const val IMAGE_SIZE = 16 * 1024

        /** The placeholder OTA chunk (`OtaWire.CHUNK`). */
        const val CHUNK = 1024

        const val INJECT_AT = 3L * CHUNK

        /** `OTA_RECV_RSP_TIMEOUT` (`ota_transmit.proto`). */
        const val TIMEOUT_RSP = 4

        val STEP_TIMEOUT = 30.seconds
        val FLASH_TIMEOUT = 120.seconds
        val REBOOT_TIMEOUT = 60.seconds

        /**
         * A Nordic Secure DFU zip with one application part. Only its shape is real: `manifest.json`, a `.bin` and an
         * init packet (`.dat`) whose `fw_version` the inspector reads; the image is filler for the simulator.
         */
        fun nordicZip(fwVersion: Int): ByteArray {
            val manifest = """{"manifest": {"application": {"bin_file": "app.bin", "dat_file": "app.dat"}}}"""
            val init = pb(1, fwVersion) + pb(2, HW_VERSION) + pb(4, 0)
            val command = pb(1, 1) + pb(2, init)
            val dat = pb(2, pb(1, command))
            val out = ByteArrayOutputStream()
            ZipOutputStream(out).use { z ->
                for ((name, bytes) in listOf("manifest.json" to manifest.encodeToByteArray(), "app.bin" to ByteArray(4096) { 7 }, "app.dat" to dat)) {
                    z.putNextEntry(ZipEntry(name))
                    z.write(bytes)
                    z.closeEntry()
                }
            }
            return out.toByteArray()
        }

        const val HW_VERSION = 52

        /** A protobuf varint field (values below 128 only, enough here). */
        fun pb(field: Int, value: Int): ByteArray = byteArrayOf((field shl 3).toByte(), value.toByte())

        /** A protobuf length-delimited field (under 128 bytes). */
        fun pb(field: Int, bytes: ByteArray): ByteArray = byteArrayOf(((field shl 3) or 2).toByte(), bytes.size.toByte()) + bytes
    }
}
