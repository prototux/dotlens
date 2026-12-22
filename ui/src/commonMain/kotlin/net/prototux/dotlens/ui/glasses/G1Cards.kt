package net.prototux.dotlens.ui.glasses

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import net.prototux.dotlens.core.device.DoubleTapAction
import net.prototux.dotlens.core.device.HeadLevelStep
import net.prototux.dotlens.ui.common.ChoiceButton
import net.prototux.dotlens.ui.common.SectionCard
import net.prototux.dotlens.ui.common.SupportingText
import net.prototux.dotlens.ui.common.ThemedButton

/** The settings only the G1 has. */
@Composable
internal fun G1Cards(ui: GlassesSettingsUi, model: GlassesSettingsModel) {
    SectionCard("Picture position") {
        LabeledSlider("Height", ui.height, GlassesLimits.HEIGHT_RANGE, enabled = true) { model.setPosition(it, ui.depth) }
        LabeledSlider("Distance", ui.depth, GlassesLimits.DEPTH_RANGE, enabled = true) { model.setPosition(ui.height, it) }
    }
    SectionCard("Level head position") {
        SupportingText("Teaches the glasses where straight ahead is; the head-up angle counts from there.")
        if (ui.levelling) {
            Text("Look straight ahead and tap either touch bar.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemedButton(onClick = { model.level(HeadLevelStep.Confirm) }) { Text("This is level") }
                TextButton(onClick = { model.level(HeadLevelStep.Cancel) }) { Text("Cancel") }
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemedButton(onClick = { model.level(HeadLevelStep.Start) }) { Text("Set") }
                TextButton(onClick = { model.level(HeadLevelStep.Reset) }) { Text("Reset") }
            }
        }
    }
    SectionCard("Touch bars") {
        ChoiceButton("Double tap: ${ui.doubleTap?.label ?: "not reported"}", DoubleTapAction.entries, { it.label }, model::setDoubleTap)
        SupportingText("Hold the left bar for Even AI, the right one to record a note. Three taps switch silent mode.")
    }
    SectionCard("Language of the glasses") {
        ChoiceButton("Choose", LANGUAGES, { it.second }, { model.setLanguage(it.first) })
        SupportingText("For the glasses' own texts. They do not report which one is set.")
    }
}

private val DoubleTapAction.label: String get() = if (this == DoubleTapAction.None) "Nothing" else name

private val LANGUAGES = listOf(
    "en" to "English", "zh" to "中文", "ja" to "日本語", "ko" to "한국어", "fr" to "Français", "de" to "Deutsch", "es" to "Español",
    "ru" to "Русский", "nl" to "Nederlands", "no" to "Norsk", "da" to "Dansk", "sv" to "Svenska", "fi" to "Suomi", "it" to "Italiano",
    "pl" to "Polski", "cs" to "Čeština", "pt" to "Português", "tr" to "Türkçe",
)
