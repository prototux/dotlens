package net.prototux.nothingeven.ui.graph.live

import net.prototux.nothingeven.core.data.config.NavigationConfig
import net.prototux.nothingeven.core.providers.settings.SettingValue

/**
 * `[navigation]` as the Navigate feature's settings (`NavigateConfig.schema`, same keys). The servers and tiles are
 * providers (D44, `navServers`) and `sign_offset` is `G2DriverConfig.navigationSignOffset`'s: neither is a feature setting.
 * Values outside the feature's ranges are clamped so a hand-edited file does not switch Navigate off.
 */
internal fun navigateValues(n: NavigationConfig): Map<String, SettingValue> = buildMap {
    put("app", SettingValue.Text(n.app))
    put("profile", SettingValue.Text(n.profile))
    put("location_source", SettingValue.Text(n.locationSource))
    put("fix_timeout_s", SettingValue.Integer(n.fixTimeoutS.coerceIn(1, 600).toLong()))
    put("origin_default", SettingValue.Text(n.originDefault))
    val lat = n.fixedLat
    val lon = n.fixedLon
    if (lat != null && lon != null) {
        put("fixed_lat", SettingValue.Real(lat.coerceIn(-90.0, 90.0)))
        put("fixed_lon", SettingValue.Real(lon.coerceIn(-180.0, 180.0)))
    }
    put("simulate_speed_mps", SettingValue.Real(n.simulateSpeedMps.coerceIn(0.1, 50.0)))
    put("units", SettingValue.Text(n.units))
    put("off_route_m", SettingValue.Real(n.offRouteM.coerceIn(5.0, 1000.0)))
    put("left_hand_traffic", SettingValue.Flag(n.leftHandTraffic))
    put("method_code", SettingValue.Integer(n.methodCode.coerceIn(0, 255).toLong()))
    put("favorites", SettingValue.Pairs(n.favorites.map(::entry)))
    put("recent", SettingValue.Pairs(n.recent.map(::entry)))
    put("minimap", SettingValue.Flag(n.minimap))
    put("overview_map", SettingValue.Flag(n.overviewMap))
    put("mini_map_rotation", SettingValue.Text(n.miniMapRotation))
    put("map_zoom", SettingValue.Integer(n.mapZoom.coerceIn(10, 19).toLong()))
}

/** `Home=10 Main St` -> (`Home`, `10 Main St`); an entry without `=` is its own name. */
private fun entry(s: String): Pair<String, String> =
    if ('=' in s) s.substringBefore('=').trim() to s.substringAfter('=').trim() else s.trim() to s.trim()

/** The recents as config.toml stores them, for the `RecentStore` the app graph gives the feature. */
fun NavigationConfig.withRecent(recent: List<Pair<String, String>>): NavigationConfig =
    copy(recent = recent.map { (name, dest) -> "$name=$dest" })
