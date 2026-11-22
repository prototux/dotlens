package net.prototux.nothingeven.core.providers.firmware

import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * This app's own [FirmwareRequestContext]: a fresh random nonce and request id per request, our user agent, and a
 * `common` value with only what the firmware check is about (the devices' serials and versions, a timestamp, the
 * platform). It does not pose as the official app; whether Even's server accepts a `common` this small is
 * unverified until capture C17 (docs/FIRMWARE-API.md §4).
 */
@OptIn(ExperimentalUuidApi::class)
class AppRequestContext(
    private val platform: String,
    private val appVersion: String,
    override val region: String? = null,
    private val clock: Clock = Clock.System,
) : FirmwareRequestContext {
    override val nonce: String = Uuid.random().toHexString()
    override val requestId: String = Uuid.random().toString()
    override val userAgent: String = "NothingEven/$appVersion ($platform)"

    override fun commonHeader(state: FirmwareDeviceState): String = listOfNotNull(
        "platform" to platform,
        "versionName" to appVersion,
        state.glassesSerial?.let { "sn" to it },
        "verL" to state.glassesLeftVersion,
        "verR" to state.glassesRightVersion,
        state.ringSerial?.let { "ringSn" to it },
        "ringVer" to state.ringVersion,
        region?.let { "region" to it },
        "ts" to clock.now().toString(),
    ).joinToString("&") { (k, v) -> "$k=${encode(v)}" }

    private fun encode(v: String): String = buildString {
        for (b in v.encodeToByteArray()) {
            val c = b.toInt().toChar()
            if (c.isLetterOrDigit() && c.code < 128 || c in "-._~") append(c) else append('%').append(HEX[(b.toInt() shr 4) and 0xF]).append(HEX[b.toInt() and 0xF])
        }
    }

    private companion object {
        const val HEX = "0123456789ABCDEF"
    }
}
