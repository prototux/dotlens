package net.prototux.nothingeven.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.model.cleartextWarning

/**
 * A text setting edited locally and stored by Save. [hint] is shown under the field unless the typed value is an
 * unencrypted URL (the D9 warning wins).
 */
@Composable
fun SavedTextField(
    label: String,
    saved: String,
    onSave: (String) -> Unit,
    placeholder: String? = null,
    hint: String? = null,
    url: Boolean = false,
    enabled: Boolean = true,
) {
    var text by remember(saved) { mutableStateOf(saved) }
    val support = (if (url) cleartextWarning(text) else null) ?: hint
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        label = { Text(label) },
        placeholder = if (placeholder != null) { { Text(placeholder) } } else null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = if (url) KeyboardType.Uri else KeyboardType.Text),
        supportingText = if (support != null) { { Text(support) } } else null,
    )
    TextButton(onClick = { onSave(text) }, enabled = enabled && text.trim() != saved) { Text("Save") }
}

/** A secret: typed, stored by Save, never shown again; [stored] says whether one is kept. */
@Composable
fun SecretSetting(label: String, stored: Boolean, onSave: (String) -> Unit, onRemove: () -> Unit, enabled: Boolean = true) {
    var text by remember(stored) { mutableStateOf("") }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        label = { Text(label) },
        placeholder = { Text(if (stored) "Stored (type to replace)" else "Not set") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        supportingText = { Text("Kept in the system's secret store") },
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { onSave(text.trim()) }, enabled = enabled && text.isNotBlank()) { Text("Save") }
        TextButton(onClick = onRemove, enabled = enabled && stored) { Text("Remove") }
    }
}

/** One radio row per option, with its help line; [disabledWhy] greys out options this build cannot use. */
@Composable
fun <T> RadioOptions(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    help: (T) -> String?,
    onPick: (T) -> Unit,
    disabledWhy: (T) -> String? = { null },
) {
    options.forEach { option ->
        val why = disabledWhy(option)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = option == selected, onClick = { onPick(option) }, enabled = why == null)
            Column(Modifier.weight(1f)) {
                Text(label(option), style = MaterialTheme.typography.bodyLarge)
                help(option)?.let { SupportingText(it) }
                why?.let { SupportingText(it, MaterialTheme.colorScheme.error) }
            }
        }
    }
}

/** A label with a menu of choices on the right. */
@Composable
fun <T> ChoiceRow(label: String, current: String, options: List<T>, optionLabel: (T) -> String, onPick: (T) -> Unit, enabled: Boolean = true) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        ChoiceButton(current, options, optionLabel, onPick, enabled)
    }
}

/** A result line under a test button: plain when it worked, error colour otherwise. */
@Composable
fun OutcomeLine(outcome: Outcome?) {
    val o = outcome ?: return
    val color = if (o is Outcome.Ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error
    SupportingText(o.label(), color)
}
