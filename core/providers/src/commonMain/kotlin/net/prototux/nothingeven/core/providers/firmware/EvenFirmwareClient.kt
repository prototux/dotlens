package net.prototux.nothingeven.core.providers.firmware

import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import net.prototux.nothingeven.core.data.firmware.FirmwareImportException
import net.prototux.nothingeven.core.data.firmware.FirmwarePackages
import net.prototux.nothingeven.core.device.firmware.FirmwareDevice
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.http.guarded

/**
 * What the client must know about the current devices to ask Even for firmware. Recovered from the 2.4.1
 * app's `_buildCommon`/`firmwareRequestVersions` (docs/FIRMWARE-API.md §4). Empty versions default to
 * `0.0.0`, as the app does.
 */
data class FirmwareDeviceState(
    val glassesSerial: String? = null,
    val glassesLeftVersion: String = "0.0.0",
    val glassesRightVersion: String = "0.0.0",
    val ringSerial: String? = null,
    val ringVersion: String = "0.0.0",
)

/**
 * The Even firmware-check and download API client (decision D35). It checks for the latest firmware, downloads
 * the glasses `.bin` or ring DFU `.zip`, verifies size and hash ([integrity]), and stores the package. It never flashes
 * anything — the OTA/DFU flow is P7, simulator-first, and no real frame is sent here.
 *
 * Every request goes through [http] (an [HttpFactory]) under [FIRMWARE_FEATURE], so the network policy governs
 * it. With the Even cloud off, a request reaches Even's servers only inside [gate].withGrant, which the caller
 * enters with the user's [FirmwareDownloadConfirmation]; without one the call is refused before any socket.
 *
 * [credentials] carries the captured `API-Auth` token and the signing key, both from the secret store. When
 * either is missing the client still runs but reports what is absent ([FirmwareCheck.signingUnknown]).
 *
 * @see docs/FIRMWARE-API.md for the recovered wire format, the signing algorithm and how to capture the token.
 */
class EvenFirmwareClient(
    private val http: HttpFactory,
    private val gate: FirmwareDownloadGate,
    /** The app's package store; a download lands next to the imported files. */
    private val store: FirmwarePackages,
    private val hashes: FirmwareHashes,
    private val credentials: FirmwareCredentials,
    private val requestContext: () -> FirmwareRequestContext,
    private val apiHost: String = FirmwareHosts.API,
    private val cdnHosts: List<String> = FirmwareHosts.CDN,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val client by lazy { http.client(FIRMWARE_FEATURE) }

    /**
     * Checks for the latest firmware for [device], given the current [state], after the user confirms. There
     * is no "list all versions" endpoint in the app; this returns the single latest package the API offers
     * (`check_latest_firmware`), or [FirmwareCheck.None] when there is nothing to install.
     */
    suspend fun checkLatest(
        device: FirmwareDevice,
        state: FirmwareDeviceState,
        confirmation: FirmwareDownloadConfirmation?,
    ): ProviderResult<FirmwareCheck> {
        val signer = credentials.signer()
            ?: return ProviderResult.Ok(FirmwareCheck.SigningUnknown(credentials.missing()))
        val result = gate.withGrant(confirmation) {
            guarded("firmware check") { requestCheck(device, state, signer, latest = true) }
        }
        return result ?: refused("firmware check")
    }

    /**
     * Downloads [info]'s file (glasses `.bin` or ring DFU `.zip`) from the CDN, verifies [DeviceOtaInfo.fileSize]
     * and [DeviceOtaInfo.fileSign], and stores it. Must run under the same confirmation as the check.
     */
    suspend fun download(
        device: FirmwareDevice,
        info: DeviceOtaInfo,
        confirmation: FirmwareDownloadConfirmation?,
    ): ProviderResult<DownloadedFirmware> {
        if (!info.hasDownloadableFirmware) {
            return ProviderResult.Failed(ProviderError.BadResponse("no downloadable firmware in the API response"))
        }
        val result = gate.withGrant(confirmation) {
            guarded("firmware download") { fetchAndStore(device, info) }
        }
        return result ?: refused("firmware download")
    }

    private suspend fun requestCheck(
        device: FirmwareDevice,
        state: FirmwareDeviceState,
        signer: EvenSignature,
        latest: Boolean,
    ): ProviderResult<FirmwareCheck> {
        val path = if (latest) "/v2/g/check_latest_firmware" else "/v2/g/check_firmware"
        val query = buildCheckQuery(device, state, signer, path)
        val url = "https://$apiHost$path"
        val response = client.get(url) { query.forEach { (k, v) -> parameter(k, v) } }
        if (!response.status.isSuccess()) {
            return ProviderResult.Failed(ProviderError.Http(response.status.value, response.bodyAsText().take(200)))
        }
        val envelope = json.decodeFromString(
            EvenApiEnvelope.serializer(DeviceOtaInfo.serializer()),
            response.bodyAsText(),
        )
        if (!envelope.isSuccess) {
            return ProviderResult.Failed(
                ProviderError.Http(envelope.code, envelope.message ?: "firmware check code ${envelope.code}"),
            )
        }
        val info = envelope.data
        return ProviderResult.Ok(
            if (info != null && info.hasDownloadableFirmware) FirmwareCheck.Available(info) else FirmwareCheck.None,
        )
    }

    private suspend fun fetchAndStore(device: FirmwareDevice, info: DeviceOtaInfo): ProviderResult<DownloadedFirmware> {
        val subPath = info.subPath!!.trimStart('/')
        var lastError: ProviderError? = null
        for (host in cdnHosts) {
            val url = "https://$host/$subPath"
            val response = client.get(url)
            if (!response.status.isSuccess()) {
                lastError = ProviderError.Http(response.status.value, "download from $host")
                continue
            }
            val bytes = response.bodyAsBytes()
            val sign = when (val checked = integrity(bytes, info)) {
                is ProviderResult.Failed -> return checked
                is ProviderResult.Ok -> checked.value
            }
            val stored = try {
                store.add(subPath.substringAfterLast('/'), bytes)
            } catch (e: FirmwareImportException) {
                return ProviderResult.Failed(ProviderError.BadResponse(e.message ?: "the download cannot be stored"))
            }
            return ProviderResult.Ok(DownloadedFirmware(stored, device, info.version!!, info.fileSign, sign, info))
        }
        return ProviderResult.Failed(lastError ?: ProviderError.Network("no CDN host answered"))
    }

    /**
     * The D35 integrity check of a download: non-empty, the API's size when it gives one, and its hash. A file
     * whose hash cannot be compared is kept only when its size was checked ([SignCheck.Skipped], not verified);
     * with neither there is nothing to check it against, so it is refused rather than stored.
     */
    private fun integrity(bytes: ByteArray, info: DeviceOtaInfo): ProviderResult<SignCheck> {
        fun refuse(why: String) = ProviderResult.Failed(ProviderError.BadResponse(why))
        if (bytes.isEmpty()) return refuse("the downloaded file is empty")
        if (info.fileSize > 0 && bytes.size.toLong() != info.fileSize) {
            return refuse("size mismatch: expected ${info.fileSize}, got ${bytes.size}")
        }
        val sign = hashes.checkSign(bytes, info.fileSign)
        return when {
            sign == SignCheck.Mismatched -> refuse("fileSign mismatch for ${info.version}")
            sign is SignCheck.Skipped && info.fileSize <= 0 ->
                refuse("${info.version} cannot be checked: ${sign.why} and no size, so it is not kept")
            else -> ProviderResult.Ok(sign)
        }
    }

    /** Builds the signed query (recovered from `_authenticateCaptured`, docs/FIRMWARE-API.md §3-4). */
    private fun buildCheckQuery(
        device: FirmwareDevice,
        state: FirmwareDeviceState,
        signer: EvenSignature,
        path: String,
    ): Map<String, String> {
        val ctx = requestContext()
        val base = linkedMapOf<String, String>()
        base["is_ring"] = (device == FirmwareDevice.Ring).toString()
        base["authv"] = "2"
        base["nonce"] = ctx.nonce
        base["request-id"] = ctx.requestId
        base["common"] = ctx.commonHeader(state)
        base["user-agent"] = ctx.userAgent
        credentials.token()?.let { base["token"] = it }
        ctx.region?.let { base["region"] = it }
        val sign = signer.sign(
            EvenSignatureInput(
                method = "GET",
                query = base,
                scalars = listOfNotNull(path, credentials.token(), ctx.nonce),
            ),
        )
        base["sign"] = sign
        return base
    }

    private fun refused(what: String): ProviderResult<Nothing> = ProviderResult.Failed(
        ProviderError.Network("$what refused: no user confirmation, or the Even firmware gate is closed"),
    )
}

/** The outcome of a firmware check. */
sealed interface FirmwareCheck {
    /** An installable package is offered. */
    data class Available(val info: DeviceOtaInfo) : FirmwareCheck

    /** The server answered but offers nothing to install. */
    data object None : FirmwareCheck

    /** The request could not be signed: [missing] names what the user still has to provide. */
    data class SigningUnknown(val missing: List<String>) : FirmwareCheck
}
