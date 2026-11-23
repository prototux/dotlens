package net.prototux.nothingeven.ui.providers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.ui.common.ChoiceButton
import net.prototux.nothingeven.ui.common.SwitchRow

/** The editor for one schema field; every edit goes to [onEdit] as text (see [FieldText]). */
@Composable
internal fun FieldEditor(f: FieldUi, onEdit: (String) -> Unit, onRemoveSecret: () -> Unit) {
    val field = f.field
    val label = field.label + if (field.required) " *" else ""
    when (field.type) {
        SettingType.Flag -> {
            val on = f.text.ifBlank { f.placeholder.orEmpty() }.toBooleanStrictOrNull() ?: false
            SwitchRow(label, on, { onEdit(it.toString()) }, supporting = field.help)
        }
        SettingType.Choice -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            ChoiceButton(f.text.ifBlank { f.placeholder ?: "Pick one" }, field.choices, { it }, onEdit)
        }
        SettingType.Secret -> SecretField(f, label, onEdit, onRemoveSecret)
        else -> OutlinedTextField(
            value = f.text,
            onValueChange = onEdit,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(label) },
            placeholder = { f.placeholder?.let { Text(it) } },
            singleLine = !field.type.multiLine,
            minLines = if (field.type.multiLine) 2 else 1,
            isError = f.error != null,
            keyboardOptions = KeyboardOptions(keyboardType = field.type.keyboard),
            // A plain-HTTP value says so in its own row below (D52), with the Allow / remove action.
            supportingText = { (f.error ?: f.warning.takeIf { f.cleartext == null } ?: field.help ?: field.type.hint)?.let { Text(it) } },
        )
    }
}

/** Masked; the stored value is never shown, only that one exists. Typing replaces it on Save. */
@Composable
private fun SecretField(f: FieldUi, label: String, onEdit: (String) -> Unit, onRemove: () -> Unit) {
    OutlinedTextField(
        value = f.text,
        onValueChange = onEdit,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        placeholder = { Text(if (f.secretStored) "Stored; type to replace" else "Not set") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        supportingText = { Text(f.field.help ?: "Kept in the system's secret store, never in the config file or its export") },
    )
    if (f.secretStored) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("A value is stored.", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = onRemove) { Text("Remove") }
        }
    }
}

private val SettingType.multiLine: Boolean get() = this == SettingType.TextList || this == SettingType.Pairs

private val SettingType.keyboard: KeyboardType
    get() = when (this) {
        SettingType.Integer -> KeyboardType.Number
        SettingType.Real -> KeyboardType.Decimal
        SettingType.Url -> KeyboardType.Uri
        else -> KeyboardType.Text
    }

private val SettingType.hint: String?
    get() = when (this) {
        SettingType.TextList -> "One per line"
        SettingType.Pairs -> "One per line: key = value"
        else -> null
    }
