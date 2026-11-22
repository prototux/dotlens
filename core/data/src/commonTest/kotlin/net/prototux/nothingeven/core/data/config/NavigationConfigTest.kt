package net.prototux.nothingeven.core.data.config

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NavigationConfigTest {
    @Test
    fun navigationRoundTripsWithFavouritesFixedPositionAndTiles() {
        val c = AppConfig(
            navigation = NavigationConfig(
                router = "valhalla", routerUrl = "http://valhalla.lan:8002", app = "osmand", locationSource = "fixed",
                fixedLat = 48.85, fixedLon = 2.35, favorites = listOf("Home=10 Main St", "Office=48.87,2.33"),
                recent = listOf("Gare de Lyon=48.8443,2.3744"), tileUrl = "https://tiles.lan/{z}/{x}/{y}.png", signOffset = 1,
            ),
        )
        assertEquals(ConfigDecode.Ok(c), ConfigToml.decode(ConfigToml.encode(c)))
        assertEquals(emptyList(), c.problems())
    }

    @Test
    fun badNavigationValuesAreProblems() {
        val c = AppConfig(
            navigation = NavigationConfig(
                router = "graphhopper", app = "vela", fixedLat = 48.0, favorites = listOf("no destination"),
                tileUrl = "https://tiles.lan/tile.png", mapZoom = 22,
            ),
        )
        val keys = c.problems().map { it.substringBefore(':') }
        listOf(
            "navigation.router", "navigation.app", "navigation.fixed_lat", "navigation.favorites", "navigation.tile_url", "navigation.map_zoom",
        ).forEach { assertTrue(it in keys, "$it in $keys") }
    }
}
