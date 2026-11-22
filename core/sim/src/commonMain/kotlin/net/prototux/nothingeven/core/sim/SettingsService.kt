package net.prototux.nothingeven.core.sim

/**
 * SID 9, `g2_setting`: settings writes (`commandId 1`, `DeviceReceiveInfoFromAPP` in f3, field numbers from
 * `proto/g2/g2_setting.proto`) and the device-info poll (`commandId 2`, `G2_BLE_PROTOCOL.md` §10).
 */
internal class SettingsService(private val fw: G2Firmware) {
    fun handle(req: Request): List<Reply> = when (req.command) {
        RECEIVE_INFO -> {
            req.fields.message(3)?.let(::applySettings)
            listOf(fw.ack(req))
        }
        RECEIVE_REQUEST -> listOf(deviceInfo(req))
        else -> fw.unmodelled(req)
    }

    /**
     * Brightness and head-up are oneofs in 2.4.1: one message carries one member, so only the members present
     * change anything (a oneof member is on the wire even when 0).
     */
    private fun applySettings(info: List<PbField>) = fw.update { v ->
        var s = v.settings
        info.message(1)?.let { b ->
            b.int(1)?.let { s = s.copy(autoBrightness = it != 0) }
            b.int(2)?.let { s = s.copy(brightness = it) }
        }
        info.message(4)?.let { h ->
            h.int(1)?.let { s = s.copy(headUpEnabled = it != 0) }
            h.int(2)?.let { s = s.copy(headUpAngle = it) }
        }
        info.message(5)?.let { s = s.copy(wearDetection = (it.int(1) ?: 0) != 0) }
        info.message(6)?.let { s = s.copy(silentMode = (it.int(1) ?: 0) != 0) }
        if (info.has(GESTURE_CONTROL_LIST)) fw.note(null, "gesture control list (f10) ignored: its numbering is unknown")
        var out = v.copy(settings = s)
        info.message(DOMINANT_HAND)?.let { out = out.copy(dominantHand = DominantHandView(it.int(1) ?: 0, it.bytes(2) ?: ByteArray(0))) }
        info.message(SHORTCUTS)?.let { out = out.copy(longPress = longPress(it)) }
        out
    }

    /** `APP_Send_Shortcut_Setting{1 glasses{1 target, 2 application}, 2 ring{1 application, 2 displayOffEnable}}`. */
    private fun longPress(m: List<PbField>): LongPressView {
        val glasses = m.message(1).orEmpty()
        val ring = m.message(2).orEmpty()
        return LongPressView(glasses.int(1) ?: 0, glasses.int(2) ?: 0, ring.int(1) ?: 0, (ring.int(2) ?: 0) != 0)
    }

    /**
     * §10 (live-confirmed): `{f1=2, f2, f4={f1=1, f2=35, f3=6, f4=2, f5=fw L, f6=fw R, f7=1, f8=30, f12=battery, f18=1}}`.
     * f2 is the request's msgId here so acks can be matched (§3); f2/f8 of the body are unidentified constants.
     */
    private fun deviceInfo(req: Request): Reply {
        val body = PbWriter().varint(1, 1).varint(2, 35).varint(3, 6).varint(4, 2)
            .string(5, fw.config.firmwareLeft).string(6, fw.config.firmwareRight)
            .varint(7, 1).varint(8, 30).varint(12, fw.battery).varint(18, 1)
        val out = PbWriter().varint(1, RECEIVE_REQUEST)
        req.msgId?.let { out.varint(2, it) }
        return Reply(G2Svc.reply(G2Svc.SETTINGS), out.msg(4, body).toByteArray(), fw.timings.nativeAck)
    }

    private companion object {
        const val RECEIVE_INFO = 1
        const val RECEIVE_REQUEST = 2
        const val GESTURE_CONTROL_LIST = 10
        const val DOMINANT_HAND = 11
        const val SHORTCUTS = 13
    }
}
