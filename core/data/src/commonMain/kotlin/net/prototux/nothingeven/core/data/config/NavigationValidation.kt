package net.prototux.nothingeven.core.data.config

/** `[navigation]` problems as `navigation.key: message` (see [problems]). */
internal fun navigationProblems(n: NavigationConfig): List<String> = buildList {
    fun rule(ok: Boolean, key: String, message: () -> String) {
        if (!ok) add("navigation.$key: ${message()}")
    }
    fun oneOf(value: String, allowed: Set<String>, key: String) = rule(value in allowed, key) { "'$value' is not one of $allowed" }
    fun url(value: String, key: String) =
        rule(value.isEmpty() || value.startsWith("https://") || value.startsWith("http://"), key) { "'$value' is not an http(s) URL" }

    oneOf(n.router, NavigationConfig.ROUTERS, "router")
    url(n.routerUrl, "router_url")
    oneOf(n.profile, NavigationConfig.PROFILES, "profile")
    oneOf(n.app, NavigationConfig.APPS, "app")
    oneOf(n.locationSource, NavigationConfig.LOCATION_SOURCES, "location_source")
    rule(n.gpsdPort in 1..65_535, "gpsd_port") { "${n.gpsdPort} is not a port" }
    rule(n.fixTimeoutS in 1..600, "fix_timeout_s") { "${n.fixTimeoutS} is outside 1..600" }
    rule((n.fixedLat == null) == (n.fixedLon == null), "fixed_lat") { "fixed_lat and fixed_lon go together" }
    rule(n.fixedLat == null || n.fixedLat in -90.0..90.0, "fixed_lat") { "${n.fixedLat} is not a latitude" }
    rule(n.fixedLon == null || n.fixedLon in -180.0..180.0, "fixed_lon") { "${n.fixedLon} is not a longitude" }
    rule(n.simulateSpeedMps > 0, "simulate_speed_mps") { "must be positive" }
    oneOf(n.units, NavigationConfig.UNITS, "units")
    rule(n.offRouteM >= 5, "off_route_m") { "must be at least 5" }
    rule(n.signOffset in -34..34, "sign_offset") { "${n.signOffset} is outside -34..34" }
    (n.favorites + n.recent).forEach { e -> rule(ENTRY.matches(e), if (e in n.favorites) "favorites" else "recent") { "'$e' is not name=destination" } }
    oneOf(n.miniMapRotation, NavigationConfig.ROTATIONS, "mini_map_rotation")
    rule(n.mapZoom in 10..19, "map_zoom") { "${n.mapZoom} is outside 10..19" }
    url(n.tileUrl, "tile_url")
    rule(n.tileUrl.isEmpty() || listOf("{z}", "{x}", "{y}").all { it in n.tileUrl }, "tile_url") { "needs {z}, {x} and {y}" }
    rule(n.osmTilesPerMinute in 1..120, "osm_tiles_per_minute") { "${n.osmTilesPerMinute} is outside 1..120" }
}

private val ENTRY = Regex("""[^=\s][^=]*=\S.*""")
