package net.prototux.nothingeven.ui.graph.live

import net.prototux.nothingeven.core.data.firmware.FirmwarePackages
import net.prototux.nothingeven.core.device.firmware.FirmwareDevice
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.firmware.DeviceOtaInfo
import net.prototux.nothingeven.core.providers.firmware.DownloadedFirmware
import net.prototux.nothingeven.core.providers.firmware.EvenFirmwareAccount
import net.prototux.nothingeven.core.providers.firmware.EvenFirmwareClient
import net.prototux.nothingeven.core.providers.firmware.FirmwareCheck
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
 * The app graph composes [gate]'s grant into its `NetSettings`. The token and signing key come from the user's
 * "Even account (firmware)" provider (D46, [account]), read for each call; while either is missing or malformed the
 * check says so in plain words and sends nothing, and [unavailable] lets the screen say it before the user asks.
 */
class LiveEvenFirmware(
    private val http: HttpFactory,
    val gate: FirmwareDownloadGate,
    private val packages: FirmwarePackages,
    private val hashes: FirmwareHashes,
    private val hmac: Hmac,
    /** The provider as stored now (both values may be absent). */
    private val account: suspend () -> EvenFirmwareAccount,
    private val requestContext: () -> FirmwareRequestContext,
    /** What the check reports about the user's devices (serials, versions). */
    private val devices: () -> FirmwareDeviceState,
) : EvenFirmwareSource {
    /** The API's answers from the last check, so a download only fetches what a confirmed check listed. */
    private val offered = mutableMapOf<Pair<FirmwareTarget, String>, DeviceOtaInfo>()

    override suspend fun unavailable(): String? {
        val a = account()
        val missing = a.missing()
        if (missing.isNotEmpty()) return notReady(missing)
        return a.problem()?.let { "Not checked: $it. Nothing was sent to Even." }
    }

    override suspend fun check(target: FirmwareTarget, approval: EvenServersApproval): Loaded<List<EvenRelease>> =
        when (val r = checked { it.checkLatest(target.device(), devices(), approval.confirmation()) }) {
            null -> Loaded.Failed(Outcome.Unsupported(unavailable().orEmpty()))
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
        return when (val r = checked { it.download(release.target.device(), info, approval.confirmation()) }) {
            null -> Loaded.Failed(Outcome.Unsupported(unavailable().orEmpty()))
            is ProviderResult.Failed -> Loaded.Failed(Outcome.Failed("Download failed: ${r.error.message}"))
            is ProviderResult.Ok -> Loaded.Ok(r.value)
        }
    }

    /**
     * Runs [call] on a client with the account as stored now; null, with nothing sent, when the account has a value
     * of the wrong shape (a missing one is reported by the client itself as `SigningUnknown`).
     */
    private suspend fun <T> checked(call: suspend (EvenFirmwareClient) -> T): T? {
        val a = account()
        if (a.problem() != null) return null
        return call(EvenFirmwareClient(http, gate, packages, hashes, a.credentials(hmac), requestContext))
    }

    /** Plain words: nothing was contacted, and where to add the [missing] items. */
    private fun notReady(missing: List<String>) =
        "Not checked: add ${missing.joinToString(" and ")} under $ACCOUNT_LABEL in Providers. Nothing was sent to Even."

    /** The screen's D35 approval is the user's yes to the warning naming these hosts. */
    private fun EvenServersApproval.confirmation() = FirmwareDownloadConfirmation.fromUser(hosts.isNotEmpty())

    private fun FirmwareTarget.device() = if (this == FirmwareTarget.Ring) FirmwareDevice.Ring else FirmwareDevice.Glasses

    private companion object {
        /** The Providers screen's name for the kind (`ProviderLabels`). */
        const val ACCOUNT_LABEL = "Even account (firmware)"
    }
}
