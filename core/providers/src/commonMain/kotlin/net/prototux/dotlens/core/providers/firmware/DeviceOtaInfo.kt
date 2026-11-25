package net.prototux.nothingeven.core.providers.firmware

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * One firmware package the Even API offers, as returned by `check_firmware`/`check_latest_firmware`
 * (field names and types recovered from the 2.4.1 app, `DeviceOtaInfo`; see docs/FIRMWARE-API.md §4).
 *
 * The downloadable artefact is [subPath] joined onto a CDN host (glasses: a `.bin`; ring: a Nordic DFU
 * `.zip`). [fileSign] is the lower-case MD5 (32 hex) or SHA-256 (64 hex) of that file; [fileSize] its
 * byte length. [mode] gives how the official app would surface the update. All strings are nullable
 * because the app treats a missing field as empty.
 */
@Serializable
data class DeviceOtaInfo(
    val id: Int = 0,
    val createdAt: String? = null,
    val updatedAt: String? = null,
    val enable: Boolean? = null,
    val fileId: Int = 0,
    val fileSign: String? = null,
    val fileSize: Long = 0,
    val message: String? = null,
    val minAppVer: String? = null,
    @Serializable(with = FirmwareUpdateModeSerializer::class)
    val mode: FirmwareUpdateMode? = null,
    val name: String? = null,
    val region: String? = null,
    val sn: String? = null,
    val subPath: String? = null,
    val title: String? = null,
    val type: Int = 0,
    val uid: Int = 0,
    val version: String? = null,
) {
    /** The app offers a download only when there is a displayable version and a non-blank [subPath]. */
    val hasDownloadableFirmware: Boolean
        get() = !version.isNullOrBlank() && !subPath.isNullOrBlank()
}

/**
 * How the official app would present an update (`FirmwareUpdateMode`, 2.4.1). The JSON carries the integer
 * on the right of each entry (recovered from `_$FirmwareUpdateModeEnumMap`): optional=1, silent=2, force=3.
 */
enum class FirmwareUpdateMode(val wire: Int) {
    Optional(1),
    Silent(2),
    Force(3),
    ;

    companion object {
        fun fromWire(value: Int): FirmwareUpdateMode? = entries.firstOrNull { it.wire == value }
    }
}

/** Maps [FirmwareUpdateMode] to and from its wire integer. */
internal object FirmwareUpdateModeSerializer : kotlinx.serialization.KSerializer<FirmwareUpdateMode> {
    override val descriptor =
        kotlinx.serialization.descriptors.PrimitiveSerialDescriptor("FirmwareUpdateMode", kotlinx.serialization.descriptors.PrimitiveKind.INT)

    override fun serialize(encoder: kotlinx.serialization.encoding.Encoder, value: FirmwareUpdateMode) =
        encoder.encodeInt(value.wire)

    override fun deserialize(decoder: kotlinx.serialization.encoding.Decoder): FirmwareUpdateMode =
        FirmwareUpdateMode.fromWire(decoder.decodeInt()) ?: FirmwareUpdateMode.Optional
}

/**
 * The Even API response envelope `{code, msg, data, details}` (recovered from `EvenApiEnvelope`, 2.4.1).
 * A successful business response carries `code == 200`; other codes are listed in docs/FIRMWARE-API.md §5.
 */
@Serializable
data class EvenApiEnvelope<T>(
    val code: Int = 0,
    @SerialName("msg") val message: String? = null,
    val data: T? = null,
    val details: kotlinx.serialization.json.JsonElement? = null,
) {
    val isSuccess: Boolean get() = code == SUCCESS_CODE

    companion object {
        const val SUCCESS_CODE = 200
    }
}
