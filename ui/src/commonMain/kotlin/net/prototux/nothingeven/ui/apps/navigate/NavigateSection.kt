package net.prototux.nothingeven.ui.apps.navigate

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import net.prototux.nothingeven.ui.apps.FeatureOffNote
import net.prototux.nothingeven.ui.common.ChoiceRow
import net.prototux.nothingeven.ui.common.NoticeBar
import net.prototux.nothingeven.ui.common.OutcomeLine
import net.prototux.nothingeven.ui.common.RadioOptions
import net.prototux.nothingeven.ui.common.SavedTextField
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.graph.Guidance
import net.prototux.nothingeven.ui.graph.Place
import net.prototux.nothingeven.ui.model.NavSource
import net.prototux.nothingeven.ui.model.RouterId
import net.prototux.nothingeven.ui.model.TileUrl
import net.prototux.nothingeven.ui.model.TravelProfile
import net.prototux.nothingeven.ui.theme.ThemedOutlinedButton

@Composable
fun NavigateSection(model: NavigateModel) {
    val ui by model.state.collectAsState()
    NoticeBar(ui.actions, model::dismissNotice)
    FeatureOffNote("Navigate", ui.enabled)
    ui.guidance?.let { GuidanceCard(it, model) }
    DestinationCard(ui, model)
    PlacesCard("Favourites", ui.favorites, ui.favorites, model, onClear = null)
    PlacesCard("Recent", ui.recent, ui.favorites, model, onClear = { model.clearRecent() })
    SourceCard(ui, model)
    RoutingCard(ui, model)
}

@Composable
private fun GuidanceCard(g: Guidance, model: NavigateModel) {
    SectionCard("Navigating to ${g.destination.name}") {
        Text(g.instruction, style = MaterialTheme.typography.bodyLarge)
        val parts = listOfNotNull(g.distanceMeters?.let(::distance), g.etaMinutes?.let { "arrival in $it min" }, "via ${g.source.label}")
        SupportingText(parts.joinToString(" · "))
        TextButton(onClick = model::stop) { Text("Stop") }
    }
}

@Composable
private fun DestinationCard(ui: NavigateUi, model: NavigateModel) {
    var query by remember { mutableStateOf(ui.search.query) }
    SectionCard("Where to") {
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("Place or address") }, singleLine = true)
        ThemedOutlinedButton(onClick = { model.search(query) }, enabled = !ui.actions.isRunning(NavigateModel.SEARCH)) {
            Text(if (ui.actions.isRunning(NavigateModel.SEARCH)) "Searching…" else "Search")
        }
        OutcomeLine(ui.search.result)
        ui.search.results.forEach { PlaceRow(it, isFavorite(it, ui.favorites), model) }
    }
}

@Composable
private fun PlacesCard(title: String, places: List<Place>, favorites: List<Place>, model: NavigateModel, onClear: (() -> Unit)?) {
    if (places.isEmpty()) return
    SectionCard(title) {
        places.forEach { PlaceRow(it, isFavorite(it, favorites), model) }
        if (onClear != null) TextButton(onClick = onClear) { Text("Clear") }
    }
}

/** By name: a search result carries its full address, the saved favourite only its short name and position. */
private fun isFavorite(place: Place, favorites: List<Place>): Boolean = favorites.any { it.name == place.name }

@Composable
private fun PlaceRow(place: Place, favorite: Boolean, model: NavigateModel) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(place.name, style = MaterialTheme.typography.bodyLarge)
            if (place.address.isNotBlank()) SupportingText(place.address)
        }
        TextButton(onClick = { model.setFavorite(place, !favorite) }) { Text(if (favorite) "Unstar" else "Star") }
        TextButton(onClick = { model.start(place) }) { Text("Go") }
    }
}

@Composable
private fun SourceCard(ui: NavigateUi, model: NavigateModel) {
    SectionCard("Guidance from") {
        val options = ui.sources.associateBy { it.source }
        RadioOptions(
            NavSource.entries, ui.settings.source, { it.label }, { it.help }, model::setSource,
            disabledWhy = { s -> options[s]?.takeUnless { it.pickable }?.status?.detail },
        )
        options[ui.settings.source]?.let { SetupSteps(it, model) }
    }
}

@Composable
private fun SetupSteps(picked: SourceOption, model: NavigateModel) {
    Text("Setup", style = MaterialTheme.typography.titleSmall)
    picked.steps.forEachIndexed { i, step -> SupportingText("${i + 1}. $step") }
    val st = picked.status ?: return
    SupportingText(st.detail, if (st.ready) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
    if (!st.ready && picked.source != NavSource.Own) {
        ThemedOutlinedButton(onClick = { model.openSetup(picked.source) }) { Text("Open ${picked.source.label} setup") }
    }
}

@Composable
private fun RoutingCard(ui: NavigateUi, model: NavigateModel) {
    val s = ui.settings
    SectionCard("Your servers") {
        SupportingText("Used when this app navigates; OsmAnd and CoMaps route themselves.")
        SavedTextField("Place search (Nominatim)", ui.geocoderUrl, model::setGeocoderUrl, placeholder = "https://nominatim.example", url = true)
        ChoiceRow("Router", s.router.label, RouterId.entries, { it.label }, model::setRouter)
        SavedTextField("Router URL", s.routerUrl, model::setRouterUrl, placeholder = if (s.router == RouterId.Osrm) "https://osrm.example" else "https://valhalla.example", url = true)
        ChoiceRow("Travel by", s.profile.label, TravelProfile.entries, { it.label }, model::setProfile)
        SavedTextField(
            "Map tiles", s.tileUrl, model::setTileUrl, placeholder = "https://tiles.example/{z}/{x}/{y}.png", url = true,
            hint = TileUrl.policyWarning(s.tileUrl) ?: "For the glasses' small and full-screen maps.",
        )
    }
}

private fun distance(m: Int): String = if (m < 1000) "$m m" else "${(m / 100) / 10.0} km"

