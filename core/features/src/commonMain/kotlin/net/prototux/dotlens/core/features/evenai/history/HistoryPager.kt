package net.prototux.nothingeven.core.features.evenai.history

import net.prototux.nothingeven.core.device.AiPrompt
import net.prototux.nothingeven.core.device.HistoryDirection
import net.prototux.nothingeven.core.device.HistoryItem
import net.prototux.nothingeven.core.device.HistoryPage
import net.prototux.nothingeven.core.device.HistoryQuery
import net.prototux.nothingeven.core.device.TurnId
import net.prototux.nothingeven.core.device.TurnRef
import net.prototux.nothingeven.core.features.evenai.LocalTime
import kotlin.coroutines.cancellation.CancellationException

/**
 * Answers the glasses' history pages from the [HistoryStore]. The paging rules are ours (the 2.4.1 messages
 * have no documented semantics; unverified on hardware):
 * - anchor 0: the newest topics (sessions);
 * - a topic's anchor: LATEST opens that topic's records, OLDER/NEWER pages the topic list from it;
 * - a record id: OLDER/NEWER pages that topic's records from it.
 * Record ids are derived from turn ids ([questionId], [answerId]); topic anchors live above [TOPIC_ANCHOR_BASE]
 * so the two never collide.
 */
class HistoryPager(private val store: HistoryStore, private val local: LocalTime) {
    suspend fun page(q: HistoryQuery): HistoryPage = try {
        answer(q)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        HistoryPage(emptyList(), hasOlder = false, hasNewer = false, failed = true)
    }

    /** The topic of [session] for a history upsert; null when it has no saved turn. */
    suspend fun topic(session: Long): HistoryItem.Topic? = store.session(session)?.let { topicOf(it) }

    private suspend fun answer(q: HistoryQuery): HistoryPage {
        val max = if (q.max in 1..MAX_PAGE) q.max else DEFAULT_PAGE
        val anchor = q.anchor
        return when {
            anchor == 0L -> topics(null, null, max, HistoryDirection.Latest)
            anchor >= TOPIC_ANCHOR_BASE -> {
                val session = anchor - TOPIC_ANCHOR_BASE
                when (q.direction) {
                    HistoryDirection.Latest -> records(session, null, HistoryDirection.Latest, max)
                    HistoryDirection.Older -> topics(session, null, max, HistoryDirection.Older)
                    HistoryDirection.Newer -> topics(null, session, max, HistoryDirection.Newer)
                }
            }
            else -> {
                val turn = store.turn(turnOf(anchor)) ?: return HistoryPage(emptyList(), false, false, failed = true)
                records(turn.session, anchor, q.direction, max)
            }
        }
    }

    private suspend fun topics(before: Long?, after: Long?, max: Int, direction: HistoryDirection): HistoryPage {
        val found = store.sessions(before, after, max + 1)
        val more = found.size > max
        val shown = if (direction == HistoryDirection.Newer) found.takeLast(max) else found.take(max)
        return HistoryPage(
            items = shown.map { topicOf(it) },
            hasOlder = if (direction == HistoryDirection.Newer) true else more,
            hasNewer = when (direction) {
                HistoryDirection.Latest -> false
                HistoryDirection.Older -> true
                HistoryDirection.Newer -> more
            },
        )
    }

    private suspend fun records(session: Long, anchor: Long?, direction: HistoryDirection, max: Int): HistoryPage {
        val all = store.turns(session).flatMap { recordsOf(it) }
        return when {
            anchor == null || direction == HistoryDirection.Latest ->
                HistoryPage(all.takeLast(max), hasOlder = all.size > max, hasNewer = false)
            direction == HistoryDirection.Older -> {
                val before = all.filter { it.recordId() < anchor }
                HistoryPage(before.takeLast(max), hasOlder = before.size > max, hasNewer = true)
            }
            else -> {
                val after = all.filter { it.recordId() > anchor }
                HistoryPage(after.take(max), hasOlder = true, hasNewer = after.size > max)
            }
        }
    }

    private fun HistoryItem.recordId(): Long = when (this) {
        is HistoryItem.Question -> ref.id
        is HistoryItem.Answer -> ref.id
        is HistoryItem.Topic -> anchor
    }

    private fun topicOf(s: AiSessionRecord) = HistoryItem.Topic(
        id = s.id,
        anchor = TOPIC_ANCHOR_BASE + s.id,
        title = s.title,
        start = s.startedAt,
        end = s.endedAt,
        records = s.turns * 2,
        timeText = local.stamp(s.startedAt),
    )

    private fun recordsOf(t: AiTurnRecord): List<HistoryItem> = listOf(
        HistoryItem.Question(TurnRef(TurnId(t.id), questionId(t.id)), t.at, t.question),
        HistoryItem.Answer(TurnRef(TurnId(t.id), answerId(t.id)), t.at, t.answer.ifEmpty { t.failed?.let { failureText(it) } ?: "" }),
    )

    companion object {
        /** Ours: what fits the glasses' list without a second request. */
        const val DEFAULT_PAGE = 10
        const val MAX_PAGE = 50

        /** Topic anchors are this plus the session id; record ids stay below it. */
        const val TOPIC_ANCHOR_BASE = 1_099_511_627_776L // 2^40

        fun questionId(turn: Long): Long = turn * 2

        fun answerId(turn: Long): Long = turn * 2 + 1

        /** The turn a record id belongs to. */
        fun turnOf(record: Long): Long = record / 2

        fun failureText(p: AiPrompt): String = when (p) {
            AiPrompt.NetworkError, AiPrompt.Disconnected -> "(no answer: no connection)"
            AiPrompt.NotUnderstood -> "(not understood)"
            AiPrompt.AudioError -> "(no audio)"
            AiPrompt.SpeechServerError -> "(the speech server did not answer)"
            AiPrompt.ServerError, AiPrompt.AiServerError -> "(the assistant server did not answer)"
            AiPrompt.Unsupported, AiPrompt.ActionFailed -> "(that did not work)"
        }
    }
}
