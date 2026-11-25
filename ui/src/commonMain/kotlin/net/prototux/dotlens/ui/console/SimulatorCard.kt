package net.prototux.nothingeven.ui.console

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.core.device.ForwardedInput
import net.prototux.nothingeven.core.device.InputSource
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.theme.ThemedOutlinedButton

/** The simulated wearer: gestures, wear and battery, so the input list and Home can be watched change. */
@Composable
internal fun SimulatorCard(model: ConsoleModel) {
    SectionCard("Simulated wearer") {
        SupportingText("Gestures reach the app only while a phone-drawn page is up, as on the real firmware.")
        ButtonRow(
            "Tap" to { model.simulateInput(ForwardedInput.Click, InputSource.RightTouchpad) },
            "Double tap" to { model.simulateInput(ForwardedInput.DoubleClick, InputSource.RightTouchpad) },
            "Scroll up" to { model.simulateInput(ForwardedInput.ScrollTop, InputSource.RightTouchpad) },
            "Scroll down" to { model.simulateInput(ForwardedInput.ScrollBottom, InputSource.RightTouchpad) },
            "Ring tap" to { model.simulateInput(ForwardedInput.Click, InputSource.Ring) },
        )
        ButtonRow(
            "Put on" to { model.simulateWorn(true) },
            "Take off" to { model.simulateWorn(false) },
            "Glasses 20 %" to { model.simulateGlassesBattery(LOW_BATTERY) },
            "Glasses 90 %" to { model.simulateGlassesBattery(HIGH_BATTERY) },
            "Ring 20 %" to { model.simulateRingBattery(LOW_BATTERY) },
            "Move ring" to { model.simulateRingMotion() },
        )
    }
}

private const val LOW_BATTERY = 20
private const val HIGH_BATTERY = 90

@Composable
private fun ButtonRow(vararg buttons: Pair<String, () -> Unit>) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        buttons.forEach { (label, onClick) -> ThemedOutlinedButton(onClick = onClick) { Text(label) } }
    }
}
