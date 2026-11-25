package net.prototux.nothingeven.device.g2.evenai

import g2.even_ai.EvenAISkillActionItem
import g2.even_ai.EvenAISkillActionUI
import g2.even_ai.EvenAISkillCalendarItem
import g2.even_ai.EvenAISkillCalendarList
import g2.even_ai.EvenAISkillFeatureUI
import g2.even_ai.EvenAISkillInfo
import g2.even_ai.EvenAISkillItemListUI
import g2.even_ai.EvenAISkillTextList
import g2.even_ai.EvenAISkillTodoItem
import g2.even_ai.EvenAISkillTodoList
import g2.even_ai.EvenAISkillValueUI
import g2.even_ai.eEvenAISkill
import g2.even_ai.eEvenAISkillDistance
import g2.even_ai.eEvenAISkillFeature
import g2.even_ai.eEvenAISkillSelectionMode
import net.prototux.nothingeven.core.device.CardApp
import net.prototux.nothingeven.core.device.CardList
import net.prototux.nothingeven.core.device.CardValue
import net.prototux.nothingeven.core.device.SkillCard
import okio.ByteString.Companion.encodeUtf8

/**
 * [SkillCard] -> SKILL payload. 2.4.1 draws the four UIs of `EvenAISkillInfo` (DELTA 2.3.2-2.4.1 §4); 2.3.2 can
 * only open a native app (`PROTOCOL_NATIVE.md` §1.4, VERIFIED for skill 3). The `skillId` sent with each 2.4.1 UI
 * and `skillParam` 1 = "show" beyond NOTIFICATION are unverified on hardware.
 */
internal object EvenAiCards {
    /** `skillParam` of an app launch; only NOTIFICATION = 1 "show" is known (§1.4). */
    const val SHOW = 1

    /** The 2.4.1 shape, with the turn ids and the card's instance id, bounded by [CardFit]. */
    fun v241(card: SkillCard, ids: AiIds): EvenAISkillInfo = CardFit.fit(card) { unbounded(it, ids) }

    private fun unbounded(card: SkillCard, ids: AiIds): EvenAISkillInfo {
        val base = Base(skillOf(card), ids, card.instance)
        return when (card) {
            is SkillCard.Choice -> base.info(actionUi = actionUi(card))
            is SkillCard.Items -> base.info(itemListUi = itemList(card))
            is SkillCard.Value -> base.info(valueUi = valueUi(card))
            is SkillCard.Launch -> featureOf(card.app)?.let { feature ->
                val ui = EvenAISkillFeatureUI(
                    feature = feature,
                    primaryText = card.title.encodeUtf8(),
                    secondaryText = card.detail.encodeUtf8(),
                )
                base.info(featureUi = ui)
            } ?: base.info(text = card.title, param = SHOW)
        }
    }

    /** The 2.3.2 shape `{streamEnable 1, skillId, skillParam 1, text " ", fTextEnd 1}`; null when 2.3.2 cannot draw it. */
    fun legacy(card: SkillCard): EvenAISkillInfo? {
        val app = (card as? SkillCard.Launch)?.app ?: return null
        val skill = legacySkillOf(app) ?: return null
        return EvenAISkillInfo(streamEnable = 1, skillId = skill, skillParam = SHOW, text = " ".encodeUtf8(), fTextEnd = 1)
    }

    private class Base(val skill: eEvenAISkill, val ids: AiIds, val instance: Int) {
        fun info(
            actionUi: EvenAISkillActionUI? = null,
            itemListUi: EvenAISkillItemListUI? = null,
            valueUi: EvenAISkillValueUI? = null,
            featureUi: EvenAISkillFeatureUI? = null,
            text: String? = null,
            param: Int = 0,
        ) = EvenAISkillInfo(
            skillId = skill,
            skillParam = param,
            text = text?.encodeUtf8(),
            actionUi = actionUi,
            itemListUi = itemListUi,
            valueUi = valueUi,
            featureUi = featureUi,
            fTextEnd = 1,
            skillInstanceId = instance,
            turnId = ids.turn,
            id = ids.id,
        )
    }

    private fun actionUi(c: SkillCard.Choice) = EvenAISkillActionUI(
        primaryText = c.title.encodeUtf8(),
        secondaryText = c.detail.encodeUtf8(),
        actions = c.options.map { EvenAISkillActionItem(actionId = it.id, text = it.text.encodeUtf8()) },
        focusedActionId = c.options.firstOrNull()?.id ?: 0,
        selectionMode = if (c.multiple) eEvenAISkillSelectionMode.SELECTION_MULTI else eEvenAISkillSelectionMode.SELECTION_SINGLE,
        minSelectionCount = 1,
        maxSelectionCount = if (c.multiple) c.options.size else 1,
    )

    private fun itemList(c: SkillCard.Items): EvenAISkillItemListUI {
        val title = c.title.encodeUtf8()
        return when (val list = c.list) {
            is CardList.Texts -> EvenAISkillItemListUI(
                resultText = title,
                textList = EvenAISkillTextList(
                    items = list.items.map { it.encodeUtf8() },
                    secondaryTexts = list.details.map { it.encodeUtf8() },
                ),
            )
            is CardList.Todos -> EvenAISkillItemListUI(
                resultText = title,
                todoList = EvenAISkillTodoList(
                    items = list.items.map {
                        EvenAISkillTodoItem(title = it.title.encodeUtf8(), dueTimeText = it.due.orEmpty().encodeUtf8(), completed = it.done)
                    },
                ),
            )
            is CardList.Events -> EvenAISkillItemListUI(
                resultText = title,
                calendarList = EvenAISkillCalendarList(
                    items = list.items.map {
                        EvenAISkillCalendarItem(
                            title = it.title.encodeUtf8(),
                            timeText = it.time.encodeUtf8(),
                            locationText = it.location.orEmpty().encodeUtf8(),
                        )
                    },
                ),
            )
        }
    }

    private fun valueUi(c: SkillCard.Value): EvenAISkillValueUI {
        val text = c.text.encodeUtf8()
        return when (val v = c.value) {
            is CardValue.Brightness -> EvenAISkillValueUI(brightnessPercent = v.percent.coerceIn(0, 100), resultText = text)
            is CardValue.Distance -> EvenAISkillValueUI(distance = distanceOf(v.step), resultText = text)
            is CardValue.Height -> EvenAISkillValueUI(heightLevel = v.level, resultText = text)
        }
    }

    private fun distanceOf(step: CardValue.Distance.Step) = when (step) {
        CardValue.Distance.Step.Near -> eEvenAISkillDistance.DISTANCE_NEAR
        CardValue.Distance.Step.Middle -> eEvenAISkillDistance.DISTANCE_MIDDLE
        CardValue.Distance.Step.Far -> eEvenAISkillDistance.DISTANCE_FAR
    }

    private fun skillOf(card: SkillCard): eEvenAISkill = when (card) {
        is SkillCard.Choice -> eEvenAISkill.SKILL_NONE
        is SkillCard.Items -> when (card.list) {
            is CardList.Todos -> eEvenAISkill.QUICKLIST
            is CardList.Events -> eEvenAISkill.CALENDAR
            is CardList.Texts -> eEvenAISkill.SKILL_NONE
        }
        is SkillCard.Value -> if (card.value is CardValue.Brightness) eEvenAISkill.BRIGHTNESS else eEvenAISkill.SKILL_NONE
        is SkillCard.Launch -> when (card.app) {
            CardApp.EvenHub -> eEvenAISkill.EVENHUB
            CardApp.Terminal -> eEvenAISkill.TERMINAL
            CardApp.EvenAi -> eEvenAISkill.EVEN_AI
            else -> legacySkillOf(card.app) ?: eEvenAISkill.SKILL_NONE
        }
    }

    /** The 2.3.2 skill ids (§1.2; the 0-indexed tables in the ocfw docs are wrong). */
    private fun legacySkillOf(app: CardApp): eEvenAISkill? = when (app) {
        CardApp.Translate -> eEvenAISkill.TRANSLATE_CTRL
        CardApp.Notifications -> eEvenAISkill.NOTIFICATION
        CardApp.Teleprompt -> eEvenAISkill.TELEPROMPT
        CardApp.Navigate -> eEvenAISkill.NAVIGATE
        CardApp.Conversate -> eEvenAISkill.CONVERSATE
        CardApp.QuickList -> eEvenAISkill.QUICKLIST
        CardApp.EvenHub, CardApp.Terminal, CardApp.EvenAi -> null
    }

    /** `eEvenAISkillFeature` has no QuickList or Notifications entry: those go as a plain 2.4.1 skill. */
    private fun featureOf(app: CardApp): eEvenAISkillFeature? = when (app) {
        CardApp.Conversate -> eEvenAISkillFeature.FEATURE_CONVERSATE
        CardApp.Translate -> eEvenAISkillFeature.FEATURE_TRANSLATE
        CardApp.Navigate -> eEvenAISkillFeature.FEATURE_NAVIGATE
        CardApp.Teleprompt -> eEvenAISkillFeature.FEATURE_TELEPROMPT
        CardApp.EvenHub -> eEvenAISkillFeature.FEATURE_EVENHUB
        CardApp.Terminal -> eEvenAISkillFeature.FEATURE_TERMINAL
        CardApp.EvenAi -> eEvenAISkillFeature.FEATURE_EVEN_AI
        CardApp.QuickList, CardApp.Notifications -> null
    }
}
