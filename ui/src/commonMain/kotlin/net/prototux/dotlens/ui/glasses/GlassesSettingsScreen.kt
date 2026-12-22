package net.prototux.dotlens.ui.glasses

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import net.prototux.dotlens.ui.common.NoticeBar
import net.prototux.dotlens.ui.common.ScreenColumn
import net.prototux.dotlens.ui.common.SectionCard
import net.prototux.dotlens.ui.common.SupportingText
import net.prototux.dotlens.ui.common.SwitchRow

@Composable
fun GlassesSettingsScreen(model: GlassesSettingsModel) {
    val ui by model.state.collectAsState()
    ScreenColumn("Display and gestures") {
        NoticeBar(ui.actions, model::dismissNotice)
        if (!ui.reported) SupportingText("Not reported by the glasses yet: the values below are defaults until they connect.")
        SectionCard("Display") {
            SwitchRow("Auto brightness", ui.autoBrightness, { model.setBrightness(ui.brightness, it) })
            LabeledSlider("Brightness", ui.brightness, GlassesLimits.BRIGHTNESS_RANGE, enabled = !ui.autoBrightness) {
                model.setBrightness(it, auto = false)
            }
        }
        SectionCard("Head-up display") {
            SwitchRow("Show the dashboard when looking up", ui.headUpEnabled, { model.setHeadUp(it, ui.headUpAngle) })
            LabeledSlider("Angle (°)", ui.headUpAngle, GlassesLimits.HEAD_UP_RANGE, enabled = ui.headUpEnabled) {
                model.setHeadUp(ui.headUpEnabled, it)
            }
            TextButton(onClick = model::resetHeadUpAngle, enabled = ui.headUpEnabled) {
                Text("Reset to default (${GlassesLimits.HEAD_UP_DEFAULT}°)")
            }
        }
        SectionCard("Behaviour") {
            SwitchRow("Wear detection", ui.wearDetection, model::setWearDetection, supporting = "The glasses only display while worn; Home shows whether they are")
            SwitchRow("Silent mode", ui.silentMode, model::setSilentMode, supporting = "No notifications on the glasses")
        }
        if (ui.g1) G1Cards(ui, model) else ShortcutMatrixCard(ui, model)
    }
}

/** Shows the value while dragging and sends it once on release, so a drag is one change on the glasses. */
@Composable
internal fun LabeledSlider(label: String, value: Int, range: IntRange, enabled: Boolean, onDone: (Int) -> Unit) {
    var dragging by remember { mutableFloatStateOf(Float.NaN) }
    val shown = if (dragging.isNaN()) value.toFloat() else dragging
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Text(shown.roundToInt().toString(), style = MaterialTheme.typography.bodyMedium)
    }
    Slider(
        modifier = Modifier.semantics { contentDescription = label },
        value = shown,
        onValueChange = { dragging = it },
        valueRange = range.first.toFloat()..range.last.toFloat(),
        enabled = enabled,
        onValueChangeFinished = {
            if (!dragging.isNaN()) onDone(dragging.roundToInt())
            dragging = Float.NaN
        },
    )
}
