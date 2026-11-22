package net.prototux.nothingeven.ui.glasses

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.core.device.Hand
import net.prototux.nothingeven.core.device.InputSource
import net.prototux.nothingeven.core.device.ShortcutAction
import net.prototux.nothingeven.core.device.ShortcutPattern
import net.prototux.nothingeven.ui.common.ChoiceButton
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText

/** Every pattern on every source (left/right temple, ring), with Apply/Revert for the whole matrix. */
@Composable
internal fun ShortcutMatrixCard(ui: GlassesSettingsUi, model: GlassesSettingsModel) {
    SectionCard("Shortcuts") {
        SupportingText("The glasses run these themselves. Changes are sent together with Apply.")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Dominant hand", style = MaterialTheme.typography.bodyLarge)
            Hand.entries.forEach { hand ->
                FilterChip(
                    selected = ui.shortcuts.dominantHand == hand,
                    onClick = { model.setDominantHand(hand) },
                    label = { Text(hand.name) },
                )
            }
        }
        InputSource.entries.forEach { source ->
            Text(sourceLabel(source), style = MaterialTheme.typography.titleSmall)
            ShortcutPattern.entries.forEach { pattern ->
                val slot = ShortcutSlot(source, pattern)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(patternLabel(pattern), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    ChoiceButton(actionLabel(ui.shortcuts.action(slot)), ShortcutAction.entries, ::actionLabel, { model.setShortcut(slot, it) })
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = model::applyShortcuts, enabled = ui.shortcutsEdited && !ui.actions.isRunning(GlassesSettingsModel.SHORTCUTS)) {
                Text("Apply")
            }
            TextButton(onClick = model::revertShortcuts, enabled = ui.shortcutsEdited) { Text("Revert") }
        }
    }
}

private fun sourceLabel(s: InputSource) = when (s) {
    InputSource.LeftTouchpad -> "Left temple"
    InputSource.RightTouchpad -> "Right temple"
    InputSource.Ring -> "R1 ring"
}

private fun patternLabel(p: ShortcutPattern) = when (p) {
    ShortcutPattern.SingleTap -> "Single tap"
    ShortcutPattern.DoubleTap -> "Double tap"
    ShortcutPattern.LongPress -> "Long press"
    ShortcutPattern.TapThenLongPress -> "Tap, then long press"
}

private fun actionLabel(a: ShortcutAction) = when (a) {
    ShortcutAction.None -> "Nothing"
    ShortcutAction.EvenAi -> "Even AI"
    ShortcutAction.QuickNote -> "Quick note"
    ShortcutAction.QuickList -> "QuickList"
    else -> a.name
}
