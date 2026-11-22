package net.prototux.nothingeven.device.g2.protocol

import kotlin.uuid.Uuid
import net.prototux.nothingeven.core.link.CharId

/**
 * G2 GATT layout, resolved by UUID (ATT handles drift between firmwares, `G2_BLE_PROTOCOL.md` §1.3).
 * The 2.4.1 app ships the same 21 UUIDs as 2.3.2 (`DELTA_2.3.2_2.4.1.md` §2).
 */
object G2Gatt {
    private fun even(suffix: String): Uuid = Uuid.parse("00002760-08c2-11e1-9073-0e8ac72e$suffix")

    private val MAIN_SERVICE = even("5450")
    private val AUDIO_SERVICE = even("6450")
    private val FILE_SERVICE = even("7450")

    /** Every AA message except the file service, both directions. */
    val MAIN_WRITE = CharId(MAIN_SERVICE, even("5401"))
    val MAIN_NOTIFY = CharId(MAIN_SERVICE, even("5402"))

    /** Microphone LC3 stream, not AA-framed (`PROTOCOL_NATIVE.md` §12). Not subscribed yet. */
    val AUDIO_NOTIFY = CharId(AUDIO_SERVICE, even("6402"))

    /** Even File Service `c4`/`c5` (ATT 0x0882/0x0884 in §1.3; v1 resolved them to 7401/7402). */
    val FILE_WRITE = CharId(FILE_SERVICE, even("7401"))
    val FILE_NOTIFY = CharId(FILE_SERVICE, even("7402"))

    /** Advertised names look like `Even G2_XX_L_YYYYYY` / `Even G2_XX_R_YYYYYY` (v1 `docs/ble-uuids.md`). */
    const val NAME_PREFIX = "Even G2_"
}

/** The R1 ring's own command channel (`RING.md`). Used by the ring driver, listed here with the G2 UUIDs. */
object R1Gatt {
    private val SERVICE = Uuid.parse("bae80001-4f05-4503-8e65-3af1f7329d1f")
    val COMMAND_WRITE = CharId(SERVICE, Uuid.parse("bae80012-4f05-4503-8e65-3af1f7329d1f"))
    val COMMAND_NOTIFY = CharId(SERVICE, Uuid.parse("bae80013-4f05-4503-8e65-3af1f7329d1f"))
}
