package net.prototux.nothingeven.core.sim.surface

import net.prototux.nothingeven.core.sim.PbWriter

/**
 * The glasses' answer to the wearer picking a phone-owned launcher entry (`PROTOCOL_NATIVE.md` §3.3, VERIFIED in
 * another implementation): EvenHub `{1:17 OS_NOTIFY_MENU_STARTUP_PACKET, 2:magic, 20:{1:itemAppId}}`.
 */
internal object HubMenuStart {
    private const val CMD_MENU_STARTUP = 17
    private const val MENU_START_FIELD = 20

    fun frame(token: Int, magic: Int): ByteArray =
        PbWriter().varint(1, CMD_MENU_STARTUP).varint(2, magic).msg(MENU_START_FIELD, PbWriter().varint(1, token)).toByteArray()
}
