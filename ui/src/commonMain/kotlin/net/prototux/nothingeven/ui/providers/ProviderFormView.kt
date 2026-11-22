package net.prototux.nothingeven.ui.providers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.common.ChoiceButton
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.model.ProviderRef
import net.prototux.nothingeven.ui.theme.ThemedOutlinedButton

/** The settings of one provider kind: implementation, fields, problems, Save / Discard / Test connection. */
@Composable
internal fun ProviderForm(form: ProviderFormUi, saving: Boolean, model: ProvidersModel) {
    ImplementationRow(form, model)
    val ref = form.ref
    if (ref == null) SupportingText(form.unavailable ?: "Nothing to configure", MaterialTheme.colorScheme.error)
    else ProviderFields(form, ref, saving, model)
}

@Composable
private fun ProviderFields(form: ProviderFormUi, ref: ProviderRef, saving: Boolean, model: ProvidersModel) {
    if (form.dashboardOwned) SupportingText("Location and symbols are set on the Dashboard screen.")
    if (form.fields.isEmpty()) SupportingText("Nothing to configure.")
    form.fields.forEach { f ->
        FieldEditor(f, { model.edit(ref, f.key, it) }, { model.removeSecret(ref, f.key) })
    }
    if (form.touched) form.problems.forEach { SupportingText(it, MaterialTheme.colorScheme.error) }
    FormActions(form, ref, saving, model)
}

@Composable
private fun ImplementationRow(form: ProviderFormUi, model: ProvidersModel) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Provider", style = MaterialTheme.typography.bodyLarge)
        when {
            form.pickedOnDashboard -> SupportingText("${form.selected?.label ?: "None"} (picked on the Dashboard screen)")
            form.options.size > 1 -> ChoiceButton(form.selected?.label ?: "Pick one", form.options, { o ->
                o.label + if (o.evenCloud) " (Even cloud)" else ""
            }, { model.select(form.kind, it.id) })
            else -> Text(form.selected?.label ?: "None", style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/** The test result itself is shown by the row's status line, above the form. */
@Composable
private fun FormActions(form: ProviderFormUi, ref: ProviderRef, saving: Boolean, model: ProvidersModel) {
    val canSave = form.edited && form.fields.none { it.error != null } && !saving
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { model.save(ref) }, enabled = canSave) { Text(if (saving) "Saving…" else "Save") }
        TextButton(onClick = { model.discard(ref) }, enabled = form.edited) { Text("Discard") }
        ThemedOutlinedButton(onClick = { model.test(ref) }, enabled = !form.test.testing) {
            Text(if (form.test.testing) "Testing…" else "Test connection")
        }
    }
}
