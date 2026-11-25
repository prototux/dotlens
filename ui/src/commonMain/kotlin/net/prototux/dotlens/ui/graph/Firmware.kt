package net.prototux.nothingeven.ui.graph

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import net.prototux.nothingeven.core.providers.firmware.FirmwareHosts

/** What a firmware package updates. */
enum class FirmwareTarget(val label: String) { Glasses("Glasses"), Ring("R1 ring") }

enum class PackageSource { Imported, Downloaded }

/**
 * A package the backend holds (the bytes stay there). [problems] are what its inspection found wrong (not a
 * package for [target], unreadable): a package with problems is never run, not even on the simulator.
 * [warnings] are checks that could not be made (a download Even gave no usable hash for): it may run on the
 * simulator, with the warning shown, but never on real hardware.
 */
data class FirmwarePackage(
    /** The backend's handle for this package; not shown. */
    val id: String,
    val target: FirmwareTarget,
    val fileName: String,
    /** Null when the package does not say. */
    val version: String?,
    val sizeBytes: Long,
    val sha256: String,
    val source: PackageSource,
    val problems: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
)

/** One version Even's servers offer. */
data class EvenRelease(val target: FirmwareTarget, val version: String, val latest: Boolean, val sizeBytes: Long? = null, val notes: String? = null)

sealed interface DownloadEvent {
    /** [total] is null when the server does not say. */
    data class Progress(val received: Long, val total: Long?) : DownloadEvent
    data class Done(val pkg: FirmwarePackage) : DownloadEvent
    data class Failed(val outcome: Outcome) : DownloadEvent
}

/**
 * One safety check before an update (PLAN §5 P7). [Unknown] means it cannot be checked in this version (the
 * glasses' update header has not been decoded yet, so model and serial cannot be read from the package);
 * an update needs every check [Passed].
 */
enum class CheckState { Passed, Failed, Unknown }

data class SafetyCheck(val label: String, val state: CheckState, val detail: String? = null)

/** The steps of an update as the screen names them; the backend maps its own (OTA or Nordic DFU) onto these. */
enum class FlashStep(val label: String) {
    Preparing("Preparing"),
    Starting("Starting the update"),
    SendingInfo("Sending the update details"),
    SendingFile("Sending the firmware"),
    Checking("Checking the result"),
    Done("Done"),
}

sealed interface FlashEvent {
    data class Step(val step: FlashStep) : FlashEvent

    data class Sending(val sent: Long, val total: Long) : FlashEvent

    /** The device (or the simulator) refused or failed; [detail] is plain language. */
    data class Failed(val step: FlashStep, val detail: String) : FlashEvent
}

/** Proof, made only by the D35 dialog, that the user agreed to contact Even's servers; one per check. */
class EvenServersApproval internal constructor(val hosts: List<String>)

/**
 * The user's per-run confirmation for one package on real hardware: the [phrase] the screen showed and what the user
 * [typed]. Only the firmware screen's model makes one, and only after every other gate passed; the backend compares
 * the two again and must still refuse while [FirmwareBackend.realFlashEnabled] is false.
 */
class RealFlashConsent internal constructor(val packageId: String, val phrase: String, val typed: String)

/**
 * Firmware updates (PLAN §5 P7, D35). The installed versions come from [DeviceBackend] (device info). Flows
 * are cold: collecting starts, cancelling aborts. Never throws.
 *
 * Safety: [rehearse] runs only on the simulator. [flash] is the real-hardware path: in this version
 * [realFlashEnabled] is false (`firmware.real_flash_enabled`), so it must refuse whatever the consent says; no
 * real update frame is sent before an official update has been captured (C16).
 */
interface FirmwareBackend {
    /** Packages imported or downloaded so far, newest first. */
    val packages: StateFlow<List<FirmwarePackage>>

    /** The hosts a check or download contacts, named in the D35 warning. */
    val evenHosts: List<String> get() = EVEN_FIRMWARE_HOSTS

    /** Ring updates (Nordic DFU) exist on Android only (D22). */
    val ringUpdates: Boolean get() = false

    /** The `firmware.real_flash_enabled` flag; false in this version. */
    val realFlashEnabled: Boolean get() = false

    /** Why [importPackage] cannot work on this platform, in plain words; null when it can. */
    val importUnavailable: String? get() = null

    /**
     * Why Even's servers cannot be checked right now (what the user has not added yet), in plain words; null when
     * they can. Reads the secret store, sends nothing.
     */
    suspend fun evenUnavailable(): String? = null

    /** Lets the user pick a file (zip or bin) through the platform's picker and inspects it. */
    suspend fun importPackage(target: FirmwareTarget): Loaded<FirmwarePackage>

    suspend fun forget(id: String): Outcome

    /** Asks Even's servers which versions exist for [target]; only with an approval from the D35 dialog. */
    suspend fun checkEven(target: FirmwareTarget, approval: EvenServersApproval): Loaded<List<EvenRelease>>

    fun download(release: EvenRelease, approval: EvenServersApproval): Flow<DownloadEvent>

    /** Live: the checks for installing [pkg] now (battery, both lenses on the same version, link quality...). */
    fun checks(pkg: FirmwarePackage): Flow<List<SafetyCheck>>

    /** The whole update against the simulator (glasses OTA or ring DFU), never real hardware. */
    fun rehearse(pkg: FirmwarePackage): Flow<FlashEvent>

    /** Real hardware. Refuses (one [FlashEvent.Failed]) while [realFlashEnabled] is false. */
    fun flash(pkg: FirmwarePackage, consent: RealFlashConsent): Flow<FlashEvent>
}

/**
 * Every host a firmware check or download may contact, named in the D35 warning: Even's API host, then the CDN
 * hosts in the official app's fall-back order (`:core:providers` `FirmwareHosts`, docs/FIRMWARE-API.md).
 */
val EVEN_FIRMWARE_HOSTS: List<String> = listOf(FirmwareHosts.API) + FirmwareHosts.CDN
