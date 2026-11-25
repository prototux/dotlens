package net.prototux.nothingeven.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.theme.LocalThemeSpec
import net.prototux.nothingeven.ui.theme.Themed
import net.prototux.nothingeven.ui.theme.ThemedOutlinedButton

/** A scrolling screen with its title (a heading for screen readers) and the theme's margins and section spacing. */
@Composable
fun ScreenColumn(title: String, content: @Composable ColumnScope.() -> Unit) {
    val tokens = LocalThemeSpec.current.tokens
    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = tokens.screenMargin, vertical = tokens.cardGap),
        verticalArrangement = Arrangement.spacedBy(tokens.cardGap),
    ) {
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
        content()
        Spacer(Modifier.height(tokens.sectionGap))
    }
}

/** A themed card; its [title] is a heading for screen readers, so they can jump from card to card. */
@Composable
fun SectionCard(title: String? = null, container: Color? = null, content: @Composable ColumnScope.() -> Unit) {
    val tokens = LocalThemeSpec.current.tokens
    val themed = Themed.cardColors()
    val colors = if (container != null) CardDefaults.cardColors(containerColor = container) else themed
    Card(modifier = Modifier.fillMaxWidth(), shape = Themed.components.card.shape, colors = colors, border = Themed.cardBorder()) {
        Column(Modifier.padding(tokens.cardInset), verticalArrangement = Arrangement.spacedBy(tokens.itemGap)) {
            if (title != null) Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true, supporting: String? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (supporting != null) Text(supporting, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled, colors = Themed.switchColors())
    }
}

@Composable
fun InfoRow(label: String, value: String, valueColor: Color = Color.Unspecified) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = valueColor)
    }
}

@Composable
fun SupportingText(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = color)
}

/** An outlined button that opens a menu of [options]; [label] names the current choice. */
@Composable
fun <T> ChoiceButton(label: String, options: List<T>, optionLabel: (T) -> String, onPick: (T) -> Unit, enabled: Boolean = true) {
    var open by remember { mutableStateOf(false) }
    Box {
        ThemedOutlinedButton(onClick = { open = true }, enabled = enabled) { Text(label) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { option ->
                DropdownMenuItem(text = { Text(optionLabel(option)) }, onClick = {
                    open = false
                    onPick(option)
                })
            }
        }
    }
}

/** The last action's result, until dismissed. */
@Composable
fun NoticeBar(status: ActionStatus, onDismiss: () -> Unit) {
    val notice = status.last ?: return
    val colors = MaterialTheme.colorScheme
    val color = when (notice.outcome) {
        is Outcome.Ok -> colors.onSurface
        is Outcome.Unsupported -> colors.onSurfaceVariant
        is Outcome.Failed -> colors.error
    }
    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${notice.action}: ${notice.outcome.label()}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = color)
            TextButton(onClick = onDismiss) { Text("Dismiss") }
        }
    }
}

fun Outcome.label(): String = when (this) {
    is Outcome.Ok -> detail ?: "OK"
    is Outcome.Unsupported -> "Not available: $detail"
    is Outcome.Failed -> "Failed: $detail"
}

fun Boolean?.yesNo(): String = when (this) {
    true -> "Yes"
    false -> "No"
    null -> "Not reported yet"
}

fun Int?.percent(): String = this?.let { "$it %" } ?: "Not reported yet"
