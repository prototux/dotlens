package net.prototux.nothingeven.ui.apps.translate

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import net.prototux.nothingeven.ui.apps.FeatureOffNote
import net.prototux.nothingeven.ui.common.ChoiceRow
import net.prototux.nothingeven.ui.common.NoticeBar
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SwitchRow
import net.prototux.nothingeven.ui.model.Languages
import net.prototux.nothingeven.ui.providers.ProviderLinkCard

@Composable
fun TranslateSection(model: TranslateModel) {
    val ui by model.state.collectAsState()
    NoticeBar(ui.actions, model::dismissNotice)
    FeatureOffNote("Translate", ui.enabled)
    SectionCard("Languages") {
        val s = ui.settings
        ChoiceRow("From", Languages.label(s.sourceLanguage), listOf(Languages.AUTO) + Languages.ALL.map { it.code }, Languages::label, model::setSource)
        ChoiceRow("Into", Languages.label(s.targetLanguage), Languages.ALL.map { it.code }, Languages::label, model::setTarget)
        SwitchRow("Show the original too", s.showOriginal, model::setShowOriginal, supporting = "The heard line above its translation")
    }
    ProviderLinkCard(model.providers, "Your speech-to-text provider hears the speech; the translation provider (your LLM or LibreTranslate) translates it.")
}
