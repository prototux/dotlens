package net.prototux.nothingeven.device.g2.protocol

import g2.g2_setting.APPRequestSettingType
import g2.g2_setting.DeviceReceiveInfoFromAPP
import g2.g2_setting.DeviceReceiveRequestFromAPP
import g2.g2_setting.DeviceReceive_Brightness
import g2.g2_setting.DeviceReceive_Head_UP_Setting
import g2.g2_setting.DeviceReceive_Silent_Mode_Setting
import g2.g2_setting.DeviceReceive_Y_Coordinate
import g2.g2_setting.G2SettingPackage
import g2.g2_setting.Wear_Detection_Setting
import g2.g2_setting.g2_settingCommandId
import net.prototux.nothingeven.device.g2.frame.ProtoPeek

/** Settings and device info on SID 9 (`G2SettingPackage`). */
object SettingMessages {
    /** v1 clamps; the firmware's own ranges are unverified on hardware. */
    val BRIGHTNESS_RANGE = 0..100
    val HEAD_UP_ANGLE_RANGE = 0..60
    val HUD_HEIGHT_RANGE = 0..12

    /** APP_REQUIRE_BASIC_SETTING: answered with battery, charging, firmware per lens (§10, LIVE-CONFIRMED). */
    fun basicInfoRequest(msgId: Int): ByteArray =
        G2SettingPackage(
            commandId = g2_settingCommandId.DeviceReceiveRequest,
            magicRandom = msgId,
            deviceReceiveRequestFromApp = DeviceReceiveRequestFromAPP(
                settingInfoType = APPRequestSettingType.APP_REQUIRE_BASIC_SETTING,
            ),
        ).encode()

    // In 2.4.1 the brightness and head-up bodies are oneofs: one message carries one member. A decoder keeps
    // only the last member of a oneof, so v1's combined {autoAdjust, level} frame set the level only.

    fun autoBrightness(msgId: Int, on: Boolean): ByteArray =
        setting(msgId, DeviceReceiveInfoFromAPP(deviceReceiveBrightness = DeviceReceive_Brightness(autoAdjust = on.toInt())))

    fun brightnessLevel(msgId: Int, level: Int): ByteArray = setting(
        msgId,
        DeviceReceiveInfoFromAPP(
            deviceReceiveBrightness = DeviceReceive_Brightness(brightnessLevel = level.coerceIn(BRIGHTNESS_RANGE)),
        ),
    )

    fun headUpSwitch(msgId: Int, enabled: Boolean): ByteArray = setting(
        msgId,
        DeviceReceiveInfoFromAPP(deviceReceiveHeadUpSetting = DeviceReceive_Head_UP_Setting(headUpSwitch = enabled.toInt())),
    )

    fun headUpAngle(msgId: Int, angle: Int): ByteArray = setting(
        msgId,
        DeviceReceiveInfoFromAPP(
            deviceReceiveHeadUpSetting = DeviceReceive_Head_UP_Setting(headUpAngle = angle.coerceIn(HEAD_UP_ANGLE_RANGE)),
        ),
    )

    /** HUD height is field 2 (`DeviceReceive_Y_Coordinate`); v1 `set_hud_height`. */
    fun hudHeight(msgId: Int, level: Int): ByteArray = setting(
        msgId,
        DeviceReceiveInfoFromAPP(
            deviceReceiveYCoordinate = DeviceReceive_Y_Coordinate(yCoordinateLevel = level.coerceIn(HUD_HEIGHT_RANGE)),
        ),
    )

    fun wearDetection(msgId: Int, on: Boolean): ByteArray = setting(
        msgId,
        DeviceReceiveInfoFromAPP(deviceReceiveWearDetection = Wear_Detection_Setting(wearDetectionSwitch = on.toInt())),
    )

    fun silentMode(msgId: Int, on: Boolean): ByteArray = setting(
        msgId,
        DeviceReceiveInfoFromAPP(deviceReceiveSilentMode = DeviceReceive_Silent_Mode_Setting(silentModeSwitch = on.toInt())),
    )

    private fun setting(msgId: Int, info: DeviceReceiveInfoFromAPP): ByteArray =
        G2SettingPackage(
            commandId = g2_settingCommandId.DeviceReceiveInfo,
            magicRandom = msgId,
            deviceReceiveInfoFromApp = info,
        ).encode()
}

/**
 * The device-info reply/notify (`09-00`/`09-01`, field 4 = `DeviceReceiveRequestFromAPP`). Read with
 * [ProtoPeek] rather than Wire because proto3 decoding turns an absent field into 0, and an unreported
 * battery must stay unknown, not 0 %.
 */
class DeviceInfoReply(
    val battery: Int?,
    val charging: Boolean?,
    val firmwareLeft: String?,
    val firmwareRight: String?,
    val brightness: Int?,
    val autoBrightness: Boolean?,
    val headUpEnabled: Boolean?,
    val headUpAngle: Int?,
    val wearDetection: Boolean?,
    val silentMode: Boolean?,
) {
    companion object {
        /** Null when [payload] carries no device-info body. */
        fun parse(payload: ByteArray): DeviceInfoReply? {
            // v1 also accepted field 5, but the 2.4.1 schema puts DeviceSendInfoToAPP there (other numbering).
            val body = ProtoPeek.lengthDelimited(payload, 4) ?: return null
            val v = ProtoPeek.topLevelVarints(body) ?: return null
            fun str(field: Int) = ProtoPeek.lengthDelimited(body, field)?.decodeToString()?.ifEmpty { null }
            fun flag(field: Int) = v[field]?.let { it != 0L }
            val reply = DeviceInfoReply(
                battery = v[12]?.toInt()?.takeIf { it in 0..100 },
                charging = flag(13),
                firmwareLeft = str(5),
                firmwareRight = str(6),
                // Field 2 is named autoBrightnessLevel; that it is the current level is inferred (v1 vector: 35).
                brightness = v[2]?.toInt(),
                autoBrightness = flag(18),
                headUpEnabled = flag(7),
                headUpAngle = v[8]?.toInt(),
                wearDetection = flag(10),
                silentMode = flag(14),
            )
            return reply.takeUnless { it.battery == null && it.firmwareLeft == null && it.firmwareRight == null && v.isEmpty() }
        }
    }
}

internal fun Boolean.toInt(): Int = if (this) 1 else 0
