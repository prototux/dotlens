package net.prototux.nothingeven.device.g2.navigate

import g2.common.eErrorCode
import g2.navigation.LocationList_msg
import g2.navigation.Navigation_Cmd_list
import g2.navigation.basic_info_msg
import g2.navigation.extend_info_msg
import g2.navigation.max_map_msg
import g2.navigation.mini_map_msg
import g2.navigation.navigation_main_msg_ctx
import net.prototux.nothingeven.core.device.navigate.Destination
import net.prototux.nothingeven.core.device.navigate.Guidance
import okio.ByteString.Companion.toByteString

/**
 * Phone-to-glasses frames of the native Navigate (SID 8, `navigation_main_msg_ctx`, `PROTOCOL_NATIVE.md` §7).
 * Only BASIC_INFO's layout is verified (capture [O] in §7); the payload field of the other commands is inferred
 * from their names. Ported from evenapp v1 `python/eveng2/protocol/native.py` (`nav_*`).
 */
object NavigationMessages {
    /** `basic_info_msg` strings are 64-byte slots (§7, DECODED `apollo-decomp-10.c:10804`). */
    const val TEXT_BYTES = 63

    /** v1 cut destination names to 40 characters for the list. */
    const val NAME_CHARS = 40

    /** `extend_info_msg.errorCode` v1 sent with an error line (FAIL). */
    private val ERROR_LINE_CODE = eErrorCode.FAIL

    /** §7: `compressMode` 0 raw, 1 RLE, 2 LZ4. We send raw. */
    const val COMPRESS_RAW = 0

    fun simple(msgId: Int, cmd: Navigation_Cmd_list): ByteArray =
        navigation_main_msg_ctx(cmd = cmd, magicRandom = msgId).encode()

    fun basicInfo(msgId: Int, g: Guidance, signCode: Int): ByteArray = navigation_main_msg_ctx(
        cmd = Navigation_Cmd_list.APP_SEND_BASIC_INFO,
        magicRandom = msgId,
        info = basic_info_msg(
            directionSignIndex = signCode,
            distance = fit(g.distance),
            roadName = fit(g.road),
            spendTime = fit(g.remainingTime),
            remainDistance = fit(g.remainingDistance),
            etaTime = fit(g.eta),
            speed = fit(g.speed),
            navigateWorkMethod = g.workMethod,
        ),
    ).encode()

    /** [list] must not be empty: no destinations is [Navigation_Cmd_list.APP_RESPONSE_LOCATION_NONE]. */
    fun locationList(msgId: Int, list: List<Destination>): ByteArray {
        require(list.isNotEmpty()) { "an empty destination list is LOCATION_NONE" }
        return navigation_main_msg_ctx(
            cmd = Navigation_Cmd_list.APP_RESPONSE_LOCATION_LIST,
            magicRandom = msgId,
            list = LocationList_msg(
                listNum = list.size,
                locationName = list.map { it.name.take(NAME_CHARS) },
                // v1: 1 = favourite, 0 = recent. Unverified on hardware.
                locationIconIndex = list.map { if (it.favorite) FAVORITE_ICON else RECENT_ICON },
            ),
        ).encode()
    }

    fun error(msgId: Int, message: String): ByteArray = navigation_main_msg_ctx(
        cmd = Navigation_Cmd_list.APP_SEND_ERROR_INFO_MSG,
        magicRandom = msgId,
        extMsg = extend_info_msg(errorCode = ERROR_LINE_CODE, errorMessage = fit(message)),
    ).encode()

    /** One fragment of a mini map (2.4.1 adds session and fragment fields; 2.3.2 firmware ignores them). */
    fun miniMap(msgId: Int, f: MapFragment, rotationDeg: Int, border: Boolean): ByteArray = navigation_main_msg_ctx(
        cmd = Navigation_Cmd_list.APP_SNED_MINI_MAP_FILE,
        magicRandom = msgId,
        miniMapData = mini_map_msg(
            mapSize = f.totalSize,
            compressMode = COMPRESS_RAW,
            mapRawData = f.bytes.toByteString(),
            rotationAngle = rotationDeg,
            miniMapBorderEn = if (border) 1 else 0,
            mapSessionId = f.session,
            mapFragmentIndex = f.index,
            mapFragmentPacketSize = f.bytes.size,
        ),
    ).encode()

    fun maxMap(msgId: Int, f: MapFragment): ByteArray = navigation_main_msg_ctx(
        cmd = Navigation_Cmd_list.APP_SEND_MAX_MAP_FILE,
        magicRandom = msgId,
        maxMapData = max_map_msg(
            mapSessionId = f.session,
            mapTotalSize = f.totalSize,
            compressMode = COMPRESS_RAW,
            mapFragmentIndex = f.index,
            mapFragmentPacketSize = f.bytes.size,
            mapRawData = f.bytes.toByteString(),
        ),
    ).encode()

    /** Cuts [s] to [TEXT_BYTES] of UTF-8 without splitting a character. */
    fun fit(s: String): String {
        if (s.encodeToByteArray().size <= TEXT_BYTES) return s
        var end = s.length
        while (end > 0 && s.substring(0, end).encodeToByteArray().size > TEXT_BYTES) end--
        // Do not leave half of a surrogate pair.
        if (end > 0 && s[end - 1].isHighSurrogate()) end--
        return s.substring(0, end)
    }

    private const val FAVORITE_ICON = 1
    private const val RECENT_ICON = 0
}
