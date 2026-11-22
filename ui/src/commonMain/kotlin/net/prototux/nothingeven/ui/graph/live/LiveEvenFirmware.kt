package net.prototux.nothingeven.ui.graph.live

import net.prototux.nothingeven.core.data.SecretKeys
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.data.firmware.FirmwarePackages
import net.prototux.nothingeven.core.device.firmware.FirmwareDevice
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.firmware.DeviceOtaInfo
import net.prototux.nothingeven.core.providers.firmware.DownloadedFirmware
import net.prototux.nothingeven.core.providers.firmware.EvenFirmwareClient
import net.prototux.nothingeven.core.providers.firmware.FirmwareCheck
import net.prototux.nothingeven.core.providers.firmware.FirmwareCredentials
import net.prototux.nothingeven.core.providers.firmware.FirmwareDeviceState
import net.prototux.nothingeven.core.providers.firmware.FirmwareDownloadConfirmation
import net.prototux.nothingeven.core.providers.firmware.FirmwareDownloadGate
import net.prototux.nothingeven.core.providers.firmware.FirmwareHashes
import net.prototux.nothingeven.core.providers.firmware.FirmwareRequestContext
import net.prototux.nothingeven.core.providers.firmware.Hmac
import net.prototux.nothingeven.ui.graph.EvenRelease
import net.prototux.nothingeven.ui.graph.EvenServersApproval
import net.prototux.nothingeven.ui.graph.FirmwareTarget
import net.prototux.nothingeven.ui.graph.Loaded
import net.prototux.nothingeven.ui.graph.Outcome

/**
 * Even's firmware check and download for the firmware screen (D35) over [EvenFirmwareClient]. The screen calls it
 * only with an `EvenServersApproval` from its warning dialog; each call opens [gate] (Even's firmware hosts, the
 * firmware feature only) for that one request, so the network policy lets it through while the Even cloud is off.
 * The app graph composes [gate]'s grant into its `NetSettings`. The token and signing key are read from the
 * secret store for each call; without them the check says what is missing and sends nothing. No screen writes them
 * yet (where the user enters them is pending the architect, docs/status.md), so [unavailable] lets the screen say so
 * before the user asks.
 */
class LiveEvenFirmware(
    private val http: HttpFactory,
    val gate: FirmwareDownloadGate,
    private val packages: FirmwarePackages,
    private val hashes: FirmwareHashes,
    private val hmac: Hmac,
    private val secrets: SecretStore,
    private val requestContext: () -> FirmwareRequestContext,
    /** What the check reports about the user's devices (serials, versions). */
    private val devices: () -> FirmwareDeviceState,
) : EvenFirmwareSource {
    /** The API's answers from the last check, so a download only fetches what a confirmed check listed. */
    private val offered = mutableMapOf<Pair<FirmwareTarget, String>, DeviceOtaInfo>()

    override suspend fun unavailable(): String? = credentials().missing().takeIf { it.isNotEmpty() }?.let(::notReady)

    override suspend fun check(target: FirmwareTarget, approval: EvenServersApproval): Loaded<List<EvenRelease>> =
        when (val r = client().checkLatest(target.device(), devices(), approval.confirmation())) {
            is ProviderResult.Failed -> Loaded.Failed(Outcome.Failed("Even's servers: ${r.error.message}"))
            is ProviderResult.Ok -> when (val c = r.value) {
                FirmwareCheck.None -> Loaded.Ok(emptyList())
                is FirmwareCheck.SigningUnknown -> Loaded.Failed(Outcome.Unsupported(notReady(c.missing)))
                is FirmwareCheck.Available -> {
                    val version = c.info.version.orEmpty()
                    offered[target to version] = c.info
                    Loaded.Ok(listOf(EvenRelease(target, version, latest = true, c.info.fileSize.takeIf { it > 0 }, c.info.message)))
                }
            }
        }

    override suspend fun download(release: EvenRelease, approval: EvenServersApproval): Loaded<DownloadedFirmware> {
        val info = offered[release.target to release.version]
            ?: return Loaded.Failed(Outcome.Failed("Check Even's servers again first"))
        return when (val r = client().download(release.target.device(), info, approval.confirmation())) {
            is ProviderResult.Failed -> Loaded.Failed(Outcome.Failed("Download failed: ${r.error.message}"))
            is ProviderResult.Ok -> Loaded.Ok(r.value)
        }
    }

    private suspend fun client(): EvenFirmwareClient = EvenFirmwareClient(http, gate, packages, hashes, credentials(), requestContext)

    private suspend fun credentials() =
        FirmwareCredentials(secrets.get(SecretKeys.FIRMWARE_EVEN_TOKEN), secrets.get(SecretKeys.FIRMWARE_SIGN_KEY), hmac)

    /** Plain words: nothing was contacted, and this version has nowhere to add the [missing] items yet. */
    private fun notReady(missing: List<String>) =
        "Not checked: this needs ${missing.joinToString(" and ")}, and this version has no place to add them yet. " +
            "Nothing was sent to Even."

    /** The screen's D35 approval is the user's yes to the warning naming these hosts. */
    private fun EvenServersApproval.confirmation() = FirmwareDownloadConfirmation.fromUser(hosts.isNotEmpty())

    private fun FirmwareTarget.device() = if (this == FirmwareTarget.Ring) FirmwareDevice.Ring else FirmwareDevice.Glasses
}
