package net.prototux.nothingeven.core.sim

import net.prototux.nothingeven.core.link.CharId
import net.prototux.nothingeven.device.g2.protocol.G2Gatt as DriverGatt
import kotlin.uuid.Uuid

/**
 * The G2 lens GATT table as the sim exposes it: the driver's own UUIDs (`ble-uuids.md`, `G2_BLE_PROTOCOL.md`
 * §1.3), so a sim lens and the driver cannot drift. Both lenses expose all five; whether the left lens has
 * the file service is unverified on hardware.
 */
object G2Gatt {
    /** The main service (`…5450`), the one a lens advertises. */
    val SERVICE: Uuid = DriverGatt.MAIN_WRITE.service

    /** §1.3: write without response, carries everything P->G. */
    val WRITE: CharId = DriverGatt.MAIN_WRITE

    /** §1.3: notify, carries every G->P frame. */
    val NOTIFY: CharId = DriverGatt.MAIN_NOTIFY

    /** §1.3 handle 0x0882, `c4`/`c5` file push; UUID `…7401` is v1's reading (unverified on hardware). */
    val FILE_WRITE: CharId = DriverGatt.FILE_WRITE

    /** §1.3 handle 0x0884, file-push acks; UUID `…7402` is v1's reading (unverified on hardware). */
    val FILE_NOTIFY: CharId = DriverGatt.FILE_NOTIFY

    /** v1 `docs/AUDIO.md`: notify, the microphone's raw LC3 packets, on both lenses. */
    val AUDIO_NOTIFY: CharId = DriverGatt.AUDIO_NOTIFY

    val ALL: Set<CharId> = setOf(WRITE, NOTIFY, FILE_WRITE, FILE_NOTIFY, AUDIO_NOTIFY)
}

/** AA service ids (header bytes 6-7): SID in the high byte, `0x20` request / `0x00` reply / `0x01` notify. */
internal object G2Svc {
    const val DASHBOARD = 0x01 // service_id_def.proto SID 1
    const val MENU = 0x03
    const val NOTIFICATION = 0x04
    const val SETTINGS = 0x09 // g2_setting; §4 calls it "device info"
    const val SYNC_INFO = 0x0D // foreground/background app announcements (`PROTOCOL_NATIVE.md` §11)
    const val ONBOARDING = 0x10
    const val RING_RELAY = 0x91 // §4 step 11, R1 registration
    const val DEV_SETTINGS = 0x80 // auth, time sync, sync_trigger keepalive
    const val DISPLAY_TRIGGER = 0x81
    const val COMMIT = 0x20
    const val INIT_30 = 0x30
    const val FILE_CMD = 0xC4
    const val FILE_DATA = 0xC5
    const val EVENHUB = 0xE0

    /** `PROTOCOL_NATIVE.md` §0.2 header byte 7. */
    const val FLAG_REPLY = 0x00
    const val FLAG_NOTIFY = 0x01

    fun sid(service: Int): Int = (service ushr 8) and 0xFF

    fun reply(sid: Int): Int = (sid shl 8) or FLAG_REPLY

    fun notify(sid: Int): Int = (sid shl 8) or FLAG_NOTIFY
}
