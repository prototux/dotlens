package net.prototux.nothingeven.device.g2.firmware

import g2.ota_transmit.eOTATransmitRsp
import net.prototux.nothingeven.core.device.firmware.OtaFailure

/**
 * `eOTATransmitRsp` to [OtaFailure]. The meanings come from the enum names only (`REPORT_BLE_PROTOCOL.md` §13 lists
 * the codes, nothing more); which step can answer which code is unverified until capture C16.
 */
internal object OtaCodes {
    /** Null for SUCCESS: not a failure. */
    fun failure(rsp: eOTATransmitRsp?): OtaFailure? = when (rsp) {
        eOTATransmitRsp.OTA_RECV_RSP_SUCCESS -> null
        eOTATransmitRsp.OTA_RECV_RSP_HEADER_ERR -> OtaFailure.HeaderRejected
        eOTATransmitRsp.OTA_RECV_RSP_PATH_ERR -> OtaFailure.PathRejected
        eOTATransmitRsp.OTA_RECV_RSP_CRC_ERR -> OtaFailure.CrcMismatch
        eOTATransmitRsp.OTA_RECV_RSP_TIMEOUT -> OtaFailure.DeviceTimeout
        eOTATransmitRsp.OTA_RECV_RSP_NO_RESOURCES -> OtaFailure.NoResources
        eOTATransmitRsp.OTA_RECV_RSP_FLASH_WRITE_ERR -> OtaFailure.FlashWriteError
        eOTATransmitRsp.OTA_RECV_RSP_CHECK_FAIL -> OtaFailure.CheckFailed
        eOTATransmitRsp.OTA_RECV_RSP_UPDATING -> OtaFailure.AlreadyUpdating
        eOTATransmitRsp.OTA_RECV_RSP_SYS_RESTART -> OtaFailure.DeviceRestarted
        eOTATransmitRsp.OTA_RECV_RSP_FAIL -> OtaFailure.DeviceFailed
        null -> OtaFailure.Protocol
    }

    /** The code's name for details shown to the user. */
    fun name(frame: OtaWire.Frame): String = frame.rsp?.name ?: "rsp ${frame.rspValue}"
}

/**
 * CRC-32 (IEEE 802.3, reflected 0xEDB88320) for the placeholder wire and [SimOtaImage]. Which CRC
 * `BleG2OtaHeader.payloadCrc32` uses is unknown until capture C16.
 */
internal object OtaCrc {
    private val TABLE = LongArray(256) { n ->
        var c = n.toLong()
        repeat(8) { c = if (c and 1L != 0L) 0xEDB88320L xor (c ushr 1) else c ushr 1 }
        c
    }

    fun crc32(data: ByteArray, from: Int = 0, to: Int = data.size): Long {
        var crc = 0xFFFFFFFFL
        for (i in from until to) crc = TABLE[((crc xor data[i].toLong()) and 0xFF).toInt()] xor (crc ushr 8)
        return crc xor 0xFFFFFFFFL
    }
}
