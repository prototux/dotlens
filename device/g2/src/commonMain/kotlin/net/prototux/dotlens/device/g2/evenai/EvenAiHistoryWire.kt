package net.prototux.nothingeven.device.g2.evenai

import g2.even_ai.EvenAIAskInfo
import g2.even_ai.EvenAIHistory
import g2.even_ai.EvenAIHistoryPageEnd
import g2.even_ai.EvenAIHistoryPageItem
import g2.even_ai.EvenAIHistoryPageRequest
import g2.even_ai.EvenAIHistoryRecord
import g2.even_ai.EvenAIHistoryTopic
import g2.even_ai.EvenAIReplyInfo
import g2.even_ai.eEvenAIHistoryDirection
import g2.even_ai.eEvenAIHistoryPacketType
import g2.even_ai.eEvenAIHistoryStatus
import net.prototux.nothingeven.core.device.HistoryDirection
import net.prototux.nothingeven.core.device.HistoryItem
import net.prototux.nothingeven.core.device.HistoryPage
import net.prototux.nothingeven.core.device.HistoryQuery
import okio.ByteString.Companion.encodeUtf8

/**
 * `EvenAIHistory` (2.4.1 only, DELTA 2.3.2-2.4.1 §4): the glasses ask for a page, the phone answers with one
 * PAGE_ITEM per entry and a PAGE_END. That PAGE_REQUEST comes from the glasses and the answer from the phone is
 * read from the message names; unverified on hardware.
 */
internal object EvenAiHistoryWire {
    fun query(r: EvenAIHistoryPageRequest): HistoryQuery =
        HistoryQuery(r.requestId, directionOf(r.direction), r.anchorId, r.maxRecords)

    /** The PAGE_ITEMs then the PAGE_END answering [query]. */
    fun page(query: HistoryQuery, page: HistoryPage): List<EvenAIHistory> {
        val direction = wire(query.direction)
        val items = page.items.mapIndexed { i, item ->
            val pageItem = when (item) {
                is HistoryItem.Topic -> EvenAIHistoryPageItem(query.requestId, direction, i, topic = topic(item))
                else -> EvenAIHistoryPageItem(query.requestId, direction, i, record = record(item))
            }
            EvenAIHistory(packetType = eEvenAIHistoryPacketType.HISTORY_PAGE_ITEM, pageItem = pageItem)
        }
        val end = EvenAIHistoryPageEnd(
            requestId = query.requestId,
            direction = direction,
            status = if (page.failed) eEvenAIHistoryStatus.HISTORY_STATUS_ERROR else eEvenAIHistoryStatus.HISTORY_STATUS_OK,
            itemCount = page.items.size,
            hasOlder = page.hasOlder,
            hasNewer = page.hasNewer,
        )
        return items + EvenAIHistory(packetType = eEvenAIHistoryPacketType.HISTORY_PAGE_END, pageEnd = end)
    }

    fun upsert(t: HistoryItem.Topic): EvenAIHistory =
        EvenAIHistory(packetType = eEvenAIHistoryPacketType.HISTORY_TOPIC_UPSERT, topic = topic(t))

    fun topic(t: HistoryItem.Topic) = EvenAIHistoryTopic(
        topicId = t.id,
        anchorId = t.anchor,
        title = ReplyChunks.truncate(t.title, MAX_TITLE_BYTES).encodeUtf8(),
        startAtUtcS = t.start.epochSeconds,
        endAtUtcS = t.end.epochSeconds,
        recordCount = t.records,
        timeText = t.timeText.encodeUtf8(),
    )

    /** Record texts are cut to one REPLY's worth: the firmware's ASK/REPLY RX struct (`PROTOCOL_NATIVE.md` §1.2). */
    private fun record(item: HistoryItem): EvenAIHistoryRecord = when (item) {
        is HistoryItem.Question -> EvenAIHistoryRecord(
            createdAtUtcS = item.at.epochSeconds,
            ask = EvenAIAskInfo(text = ReplyChunks.truncate(item.text).encodeUtf8(), turnId = item.ref.turn.value, id = item.ref.id),
        )
        is HistoryItem.Answer -> EvenAIHistoryRecord(
            createdAtUtcS = item.at.epochSeconds,
            reply = EvenAIReplyInfo(
                text = ReplyChunks.truncate(item.text).encodeUtf8(),
                fTextEnd = 1,
                turnId = item.ref.turn.value,
                id = item.ref.id,
            ),
        )
        is HistoryItem.Topic -> error("a topic is not a record")
    }

    private fun directionOf(d: eEvenAIHistoryDirection): HistoryDirection = when (d) {
        eEvenAIHistoryDirection.HISTORY_OLDER -> HistoryDirection.Older
        eEvenAIHistoryDirection.HISTORY_NEWER -> HistoryDirection.Newer
        eEvenAIHistoryDirection.HISTORY_LATEST, eEvenAIHistoryDirection.HISTORY_DIRECTION_UNKNOWN -> HistoryDirection.Latest
    }

    private fun wire(d: HistoryDirection): eEvenAIHistoryDirection = when (d) {
        HistoryDirection.Latest -> eEvenAIHistoryDirection.HISTORY_LATEST
        HistoryDirection.Older -> eEvenAIHistoryDirection.HISTORY_OLDER
        HistoryDirection.Newer -> eEvenAIHistoryDirection.HISTORY_NEWER
    }

    /** Ours: a topic title is one line on the list; the firmware's limit is unknown. */
    private const val MAX_TITLE_BYTES = 64
}
