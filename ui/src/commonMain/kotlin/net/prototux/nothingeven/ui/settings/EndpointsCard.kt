package net.prototux.nothingeven.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.common.label
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.model.Endpoint
import net.prototux.nothingeven.ui.model.EndpointKind

/** Kinds whose endpoint also names a model (OpenAI-compatible APIs). */
private val WITH_MODEL = setOf(EndpointKind.Llm, EndpointKind.Stt, EndpointKind.Tts)

@Composable
internal fun EndpointsCard(ui: SettingsUi, model: SettingsModel) {
    SectionCard("Endpoints") {
        SupportingText("Your own services. Test sends one request through the app's HTTP client.")
        EndpointKind.entries.forEachIndexed { i, kind ->
            if (i > 0) HorizontalDivider()
            EndpointRow(ui.settings.endpoint(kind), ui.checks[kind] ?: EndpointCheck(), model)
        }
    }
}

/** Edited locally; Save stores it, Test checks what is typed (saved or not). */
@Composable
private fun EndpointRow(saved: Endpoint, check: EndpointCheck, model: SettingsModel) {
    var url by remember(saved) { mutableStateOf(saved.url) }
    var modelName by remember(saved) { mutableStateOf(saved.model) }
    val edited = url != saved.url || modelName != saved.model
    Text(saved.kind.label, style = MaterialTheme.typography.titleSmall)
    OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth(), label = { Text("URL") }, placeholder = { Text(saved.kind.hint) }, singleLine = true)
    if (saved.kind in WITH_MODEL) {
        OutlinedTextField(modelName, { modelName = it }, Modifier.fillMaxWidth(), label = { Text("Model") }, singleLine = true)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { model.setEndpoint(saved.kind, url.trim(), modelName.trim()) }, enabled = edited) { Text("Save") }
        OutlinedButton(onClick = { model.testEndpoint(saved.copy(url = url.trim(), model = modelName.trim())) }, enabled = !check.testing) {
            Text(if (check.testing) "Testing…" else "Test connection")
        }
    }
    check.result?.let { r ->
        val color = if (r is Outcome.Ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error
        SupportingText(r.label(), color)
    }
}
