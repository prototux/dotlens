package net.prototux.nothingeven.ui.onboarding

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.common.NoticeBar
import net.prototux.nothingeven.ui.devices.BackgroundCard
import net.prototux.nothingeven.ui.devices.BackgroundModel
import net.prototux.nothingeven.ui.devices.DevicesModel
import net.prototux.nothingeven.ui.shell.Route
import net.prototux.nothingeven.ui.theme.LocalThemeSpec
import net.prototux.nothingeven.ui.theme.ThemedButton

/**
 * The first-run flow, full screen: one step at a time with Back, Skip setup and Next. [onOpen] leaves the flow for
 * a screen of the app (Providers), ending it first.
 */
@Composable
fun FirstRunScreen(model: FirstRunModel, devices: DevicesModel, onOpen: (Route) -> Unit, background: BackgroundModel? = null) {
    val ui by model.state.collectAsState()
    val allowed = background?.state?.collectAsState()?.value?.view?.allowed ?: true
    val tokens = LocalThemeSpec.current.tokens
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(
            Modifier.weight(1f).widthIn(max = MAX_WIDTH).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = tokens.screenMargin, vertical = tokens.sectionGap),
            verticalArrangement = Arrangement.spacedBy(tokens.cardGap),
        ) {
            Text("Step ${ui.index + 1} of ${ui.steps.size}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            LinearProgressIndicator(progress = { (ui.index + 1f) / ui.steps.size }, modifier = Modifier.fillMaxWidth())
            Text(ui.step.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
            NoticeBar(ui.actions, model::dismissNotice)
            when (ui.step) {
                FirstRunStep.Theme -> ThemeStep(ui, model)
                FirstRunStep.Permissions -> PermissionsStep(ui, model)
                FirstRunStep.Glasses -> GlassesStep(ui, devices)
                FirstRunStep.Ring -> RingStep(ui, devices)
                FirstRunStep.Background -> background?.let { BackgroundCard(it, title = null) }
                FirstRunStep.EvenCloud -> EvenCloudStep()
                FirstRunStep.Providers -> ProvidersStep(model) {
                    model.finish()
                    onOpen(Route.Providers)
                }
            }
        }
        StepBar(ui, model, allowed)
    }
}

@Composable
private fun StepBar(ui: FirstRunUi, model: FirstRunModel, backgroundAllowed: Boolean) {
    val tokens = LocalThemeSpec.current.tokens
    Row(
        Modifier.widthIn(max = MAX_WIDTH).fillMaxWidth().padding(horizontal = tokens.screenMargin, vertical = tokens.cardGap),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (ui.index > 0) TextButton(onClick = { model.back() }) { Text("Back") }
        Spacer(Modifier.weight(1f))
        if (!ui.last) TextButton(onClick = model::finish) { Text("Skip setup") }
        ThemedButton(onClick = model::next) { Text(nextLabel(ui, backgroundAllowed)) }
    }
}

/** "Later" where the step was not done, so skipping a pairing reads as a choice. */
private fun nextLabel(ui: FirstRunUi, backgroundAllowed: Boolean): String = when {
    ui.last -> "Finish"
    ui.step == FirstRunStep.Glasses && !ui.glassesPaired -> "Later"
    ui.step == FirstRunStep.Ring && !ui.ringPaired -> "No ring / later"
    ui.step == FirstRunStep.Background && !backgroundAllowed -> "Later"
    else -> "Next"
}

private val MAX_WIDTH = 640.dp
