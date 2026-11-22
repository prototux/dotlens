package net.prototux.nothingeven.core.sim.evenai

import net.prototux.nothingeven.core.sim.PbField
import net.prototux.nothingeven.core.sim.int
import net.prototux.nothingeven.core.sim.message
import net.prototux.nothingeven.core.sim.messages
import net.prototux.nothingeven.core.sim.string
import net.prototux.nothingeven.core.sim.strings
import net.prototux.nothingeven.core.sim.varint

/**
 * `EvenAISkillInfo` and history payloads by field number (`even_ai.proto` 2.4.1): skill `{2 skillId, 4 text,
 * 7 skillInstanceId, 8 actionUi, 9 itemListUi, 10 valueUi, 11 featureUi}`. 2.3.2 firmware knows only 1-6.
 */
internal object SimCards {
    fun decode(s: List<PbField>, v241: Boolean): SimCard {
        val skillId = s.int(2) ?: 0
        val instance = if (v241) s.int(7) ?: 0 else 0
        val plain = SimCard("skill", instance, skillId, s.string(4).orEmpty())
        if (!v241) return plain
        s.message(8)?.let { a ->
            val options = a.messages(3).map { (it.int(1) ?: 0) to it.string(2).orEmpty() }
            return SimCard("action", instance, skillId, a.string(1).orEmpty(), options = options)
        }
        s.message(9)?.let { l ->
            val items = l.message(2)?.strings(1)
                ?: l.message(3)?.messages(1)?.map { it.string(1).orEmpty() }
                ?: l.message(4)?.messages(1)?.map { it.string(1).orEmpty() }
                ?: emptyList()
            return SimCard("itemList", instance, skillId, l.string(1).orEmpty(), items = items)
        }
        s.message(10)?.let { v ->
            return SimCard("value", instance, skillId, v.string(4).orEmpty(), value = v.int(1) ?: v.int(2) ?: v.int(3) ?: 0)
        }
        s.message(11)?.let { f ->
            return SimCard("feature", instance, skillId, f.string(2).orEmpty(), feature = f.int(1) ?: 0)
        }
        return plain
    }

    /** A PAGE_ITEM `{1 requestId, 2 direction, 3 itemIndex, 4 topic | 5 record}`. */
    fun historyItem(item: List<PbField>): SimHistoryItem? {
        item.message(4)?.let { return topic(it) }
        val record = item.message(5) ?: return null
        record.message(2)?.let { ask -> return SimHistoryItem.Record(ask.varint(8) ?: 0, ask.varint(7) ?: 0, true, ask.string(4).orEmpty()) }
        record.message(3)?.let { r -> return SimHistoryItem.Record(r.varint(9) ?: 0, r.varint(8) ?: 0, false, r.string(4).orEmpty()) }
        return null
    }

    /** `EvenAIHistoryTopic {1 topicId, 2 anchorId, 3 title, 4 start, 5 end, 6 recordCount, 7 timeText}`. */
    fun topic(t: List<PbField>) =
        SimHistoryItem.Topic(t.varint(1) ?: 0, t.varint(2) ?: 0, t.string(3).orEmpty(), t.int(6) ?: 0)
}
