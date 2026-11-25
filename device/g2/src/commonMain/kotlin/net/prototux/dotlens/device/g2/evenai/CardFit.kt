package net.prototux.nothingeven.device.g2.evenai

import g2.even_ai.EvenAISkillInfo
import net.prototux.nothingeven.core.device.CardList
import net.prototux.nothingeven.core.device.SkillCard

/**
 * Bounds a SKILL payload like ASK/REPLY (P4 review: cards were unbounded). Every text is cut to [FIELD_BYTES],
 * a list or option set to [MAX_ITEMS], then trailing entries go until the encoded card fits [MAX_BYTES]. All
 * three limits are ours, unverified on hardware: the 512 B is the reply limit (`ReplyChunks.MAX_BYTES`).
 */
internal object CardFit {
    const val MAX_BYTES = ReplyChunks.MAX_BYTES
    const val FIELD_BYTES = 128
    const val MAX_ITEMS = 10

    fun fit(card: SkillCard, build: (SkillCard) -> EvenAISkillInfo): EvenAISkillInfo {
        var items = MAX_ITEMS
        while (true) {
            val info = build(clip(card, items))
            if (items <= 1 || info.encode().size <= MAX_BYTES) return info
            items--
        }
    }

    private fun clip(card: SkillCard, items: Int): SkillCard = when (card) {
        is SkillCard.Choice -> card.copy(
            title = t(card.title),
            detail = t(card.detail),
            options = card.options.take(items).map { it.copy(text = t(it.text)) },
        )
        is SkillCard.Items -> card.copy(title = t(card.title), list = clip(card.list, items))
        is SkillCard.Value -> card.copy(text = t(card.text))
        is SkillCard.Launch -> card.copy(title = t(card.title), detail = t(card.detail))
    }

    private fun clip(list: CardList, items: Int): CardList = when (list) {
        is CardList.Texts -> CardList.Texts(list.items.take(items).map(::t), list.details.take(items).map(::t))
        is CardList.Todos -> CardList.Todos(list.items.take(items).map { it.copy(title = t(it.title), due = it.due?.let(::t)) })
        is CardList.Events -> CardList.Events(
            list.items.take(items).map { it.copy(title = t(it.title), time = t(it.time), location = it.location?.let(::t)) },
        )
    }

    private fun t(s: String) = ReplyChunks.truncate(s, FIELD_BYTES)
}
