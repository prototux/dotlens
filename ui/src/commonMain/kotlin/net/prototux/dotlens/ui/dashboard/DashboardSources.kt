package net.prototux.nothingeven.ui.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.core.features.dashboard.DashboardFeature
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.model.WeatherLocation

/** Edited locally; Save hands the text to the model, which checks it. */
@Composable
internal fun WeatherCard(saved: WeatherLocation?, model: DashboardModel) {
    var name by remember(saved) { mutableStateOf(saved?.name.orEmpty()) }
    var lat by remember(saved) { mutableStateOf(saved?.latitude?.toString().orEmpty()) }
    var lon by remember(saved) { mutableStateOf(saved?.longitude?.toString().orEmpty()) }
    val edited = name != saved?.name.orEmpty() || lat != saved?.latitude?.toString().orEmpty() ||
        lon != saved?.longitude?.toString().orEmpty()
    SectionCard("Weather location") {
        SupportingText("Coordinates in decimal degrees, e.g. from a map app. Searching by place name comes later.")
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Place name (shown on the glasses)") }, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(lat, { lat = it }, Modifier.weight(1f), label = { Text("Latitude") }, singleLine = true, keyboardOptions = DECIMAL)
            OutlinedTextField(lon, { lon = it }, Modifier.weight(1f), label = { Text("Longitude") }, singleLine = true, keyboardOptions = DECIMAL)
        }
        if (saved == null) SupportingText("Not set: the weather widget has nothing to show.")
        TextButton(onClick = { model.setWeatherLocation(name, lat, lon) }, enabled = edited) { Text("Save") }
    }
}

@Composable
internal fun StocksCard(ui: DashboardUi, model: DashboardModel) {
    val savedText = ui.stockSymbols.joinToString(", ")
    var text by remember(savedText) { mutableStateOf(savedText) }
    SectionCard("Stock symbols") {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Symbols") },
            placeholder = { Text("AAPL, AIR.PA, ^GSPC") },
            minLines = 2,
        )
        SupportingText("Separated by commas or spaces, in display order. The glasses show the first ${DashboardFeature.MAX_STOCKS}.")
        if (ui.hiddenSymbols.isNotEmpty()) SupportingText("Not shown: ${ui.hiddenSymbols.joinToString()}")
        TextButton(onClick = { model.setStockSymbols(text) }, enabled = text != savedText) { Text("Save") }
    }
}

private val DECIMAL = KeyboardOptions(keyboardType = KeyboardType.Decimal)
