package net.prototux.nothingeven.device.g2.quicklist

import g2.quicklist.QuicklistDataPackage
import g2.quicklist.QuicklistItem
import g2.quicklist.QuicklistMultItems
import g2.quicklist.eQuicklistCommandId
import g2.quicklist.eQuicklistDataType
import g2.quicklist.eQuicklistTsType
import net.prototux.nothingeven.core.device.quicklist.QuickListEntry
import okio.ByteString
import okio.ByteString.Companion.toByteString

/**
 * Phone -> glasses QuickList messages (SID 12, `quicklist.proto`; ported from evenapp v1
 * `python/eveng2/protocol/native.py` QuickList section, flows in v1 `PROTOCOL_NATIVE.md` §8).
 */
internal object QuickListMessages {
    const val SID = 12

    /** "At most 20 items" (§8, DECODED from the firmware). */
    const val MAX_ITEMS = 20

    /** "A title is truncated to 200 B" (§8, DECODED). */
    const val MAX_TITLE_BYTES = 200

    /** The glasses page 5 rows, pivot ± 2 (v1 `QL_PAGE`, the app's `quicklistPageSlice()`). */
    const val PAGE = 5

    /** The whole list; `totalCount` 0 empties it on the glasses (§8 warning). */
    fun full(msgId: Int, rows: List<QuickListEntry>): ByteArray = multi(msgId, eQuicklistDataType.FULL_UPDATE, rows, 0)

    /** A paging answer: [rows] starting at list position [firstIndex] (v1 `respondPagingByUid`, INFERRED form). */
    fun slice(msgId: Int, rows: List<QuickListEntry>, firstIndex: Int): ByteArray =
        multi(msgId, eQuicklistDataType.ADD, rows, firstIndex)

    /** One changed row at [index] (v1 `quicklist_item`). */
    fun item(msgId: Int, row: QuickListEntry, index: Int): ByteArray = QuicklistDataPackage(
        commandId = eQuicklistCommandId.ITEM,
        magicRandom = msgId,
        item = wireItem(row, index),
    ).encode()

    private fun multi(msgId: Int, type: eQuicklistDataType, rows: List<QuickListEntry>, firstIndex: Int): ByteArray =
        QuicklistDataPackage(
            commandId = eQuicklistCommandId.MULT_ITEMS,
            magicRandom = msgId,
            multItems = QuicklistMultItems(
                dataType = type,
                totalCount = rows.size,
                items = rows.mapIndexed { i, row -> wireItem(row, firstIndex + i) },
            ),
        ).encode()

    /**
     * "Tasks with no reminder send timestamp = 0, tsType = 2 (TIME)" (§8). A reminder goes out as epoch seconds
     * with DATETIME: v1 sent seconds; the unit is unverified on hardware.
     */
    private fun wireItem(row: QuickListEntry, index: Int) = QuicklistItem(
        uid = row.uid,
        index = index,
        isCompleted = if (row.done) 1 else 0,
        timestamp = row.reminder?.epochSeconds ?: 0,
        title = title(row.title),
        tsType = if (row.reminder == null) eQuicklistTsType.TIME else eQuicklistTsType.DATETIME,
    )

    /**
     * The app's `_encodeTitleBytes`: UTF-8 cut on a codepoint boundary at [MAX_TITLE_BYTES], plus a trailing NUL
     * ("without the NUL the item renders wrong", §8).
     */
    fun title(text: String): ByteString {
        val utf8 = text.encodeToByteArray()
        var end = minOf(utf8.size, MAX_TITLE_BYTES)
        // Back off continuation bytes (10xxxxxx) so the cut never splits a codepoint.
        if (end < utf8.size) while (end > 0 && (utf8[end].toInt() and 0xC0) == 0x80) end--
        return (utf8.copyOf(end) + 0).toByteString()
    }
}
