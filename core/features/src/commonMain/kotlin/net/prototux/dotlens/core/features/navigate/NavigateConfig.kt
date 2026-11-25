package net.prototux.nothingeven.core.features.navigate

import net.prototux.nothingeven.core.features.Feature
import net.prototux.nothingeven.core.providers.nav.LatLon
import net.prototux.nothingeven.core.providers.nav.TravelProfile
import net.prototux.nothingeven.core.providers.settings.SettingError
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** The Navigate feature's settings: `[navigation]` in config.toml, same keys (the servers are the providers'). */
data class NavigateConfig(
    val app: String,
    val profile: TravelProfile,
    val locationSource: String,
    val fixTimeout: Duration,
    val originDefault: String,
    val fixed: LatLon?,
    val simulateSpeed: Double,
    val imperial: Boolean,
    val offRouteM: Double,
    val leftHandTraffic: Boolean,
    val methodCode: Int,
    val favorites: List<Pair<String, String>>,
    val recent: List<Pair<String, String>>,
    val miniMap: Boolean,
    val overviewMap: Boolean,
    val rotateOnPhone: Boolean,
    val mapZoom: Int,
) {
    companion object {
        const val OWN = "own"
        val APPS = listOf(OWN, "osmand", "comaps")
        val SOURCES = listOf("auto", "phone", "gpsd", "fixed", "simulate")

        val schema = SettingsSchema(
            listOf(
                Feature.enabledField(default = true),
                SettingField("app", SettingType.Choice, "Navigation app", default = SettingValue.Text(OWN), choices = APPS),
                SettingField("profile", SettingType.Choice, "Travel by", default = SettingValue.Text("foot"), choices = listOf("foot", "bike", "car")),
                SettingField("location_source", SettingType.Choice, "Position", default = SettingValue.Text("auto"), choices = SOURCES),
                SettingField("fix_timeout_s", SettingType.Integer, "Wait for a position (s)", default = SettingValue.Integer(30), range = 1.0..600.0),
                SettingField("origin_default", SettingType.Text, "Start address without a position", default = SettingValue.Text("")),
                SettingField("fixed_lat", SettingType.Real, "Fixed latitude", range = -90.0..90.0),
                SettingField("fixed_lon", SettingType.Real, "Fixed longitude", range = -180.0..180.0),
                SettingField("simulate_speed_mps", SettingType.Real, "Simulated speed (m/s)", default = SettingValue.Real(1.4), range = 0.1..50.0),
                SettingField("units", SettingType.Choice, "Units", default = SettingValue.Text("metric"), choices = listOf("metric", "imperial")),
                SettingField("off_route_m", SettingType.Real, "Off route after (m)", default = SettingValue.Real(45.0), range = 5.0..1000.0),
                SettingField("left_hand_traffic", SettingType.Flag, "Left-hand traffic", default = SettingValue.Flag(false)),
                SettingField("method_code", SettingType.Integer, "Glasses travel-mode code", default = SettingValue.Integer(1), range = 0.0..255.0),
                SettingField("favorites", SettingType.Pairs, "Favourites", default = SettingValue.Pairs(emptyList())),
                SettingField("recent", SettingType.Pairs, "Recent destinations", default = SettingValue.Pairs(emptyList())),
                SettingField("minimap", SettingType.Flag, "Small map", default = SettingValue.Flag(true)),
                SettingField("overview_map", SettingType.Flag, "Overview map", default = SettingValue.Flag(true)),
                SettingField(
                    "mini_map_rotation", SettingType.Choice, "Small map turned by", default = SettingValue.Text("glasses"),
                    choices = listOf("glasses", "phone"),
                ),
                SettingField("map_zoom", SettingType.Integer, "Map zoom", default = SettingValue.Integer(17), range = 10.0..19.0),
            ),
            listOf(::fixedTogether),
        )

        fun from(v: SettingValues): NavigateConfig {
            val lat = v.realOrNull("fixed_lat")
            val lon = v.realOrNull("fixed_lon")
            return NavigateConfig(
                app = v.text("app"),
                profile = when (v.text("profile")) {
                    "bike" -> TravelProfile.Bike
                    "car" -> TravelProfile.Car
                    else -> TravelProfile.Foot
                },
                locationSource = v.text("location_source"),
                fixTimeout = v.int("fix_timeout_s").seconds,
                originDefault = v.text("origin_default"),
                fixed = if (lat != null && lon != null) LatLon(lat, lon) else null,
                simulateSpeed = v.real("simulate_speed_mps"),
                imperial = v.text("units") == "imperial",
                offRouteM = v.real("off_route_m"),
                leftHandTraffic = v.flag("left_hand_traffic"),
                methodCode = v.int("method_code").toInt(),
                favorites = v.pairs("favorites"),
                recent = v.pairs("recent"),
                miniMap = v.flag("minimap"),
                overviewMap = v.flag("overview_map"),
                rotateOnPhone = v.text("mini_map_rotation") == "phone",
                mapZoom = v.int("map_zoom").toInt(),
            )
        }

        private fun fixedTogether(v: SettingValues): SettingError? =
            if (v.has("fixed_lat") != v.has("fixed_lon")) SettingError("fixed_lat", "fixed_lat and fixed_lon go together") else null
    }
}
