package net.prototux.nothingeven.ui.model

/** Where turn-by-turn guidance comes from (D28). */
enum class NavSource(override val config: String, val label: String, val help: String, val androidOnly: Boolean) : ConfigValue {
    Own("own", "This app", "Routes from your geocoder and router, positions from this device", false),
    OsmAnd("osmand", "OsmAnd", "OsmAnd navigates; its turn updates go to the glasses (OsmAnd API)", true),
    CoMaps("comaps", "CoMaps", "CoMaps navigates; its navigation notification is read (distance and street, no arrival time)", true),
}

enum class RouterId(override val config: String, val label: String) : ConfigValue {
    Osrm("osrm", "OSRM"),
    Valhalla("valhalla", "Valhalla"),
}

/** The travel mode (`[navigation] profile`); the router maps it to its own names. */
enum class TravelProfile(override val config: String, val label: String) : ConfigValue {
    Walk("foot", "On foot"),
    Bike("bike", "Bicycle"),
    Car("car", "Car"),
}

data class NavigateSettings(
    val source: NavSource = NavSource.Own,
    val router: RouterId = RouterId.Osrm,
    /** Empty: no routing with [NavSource.Own]. */
    val routerUrl: String = "",
    val profile: TravelProfile = TravelProfile.Walk,
    /** Raster tile template with `{z}`, `{x}`, `{y}`, for the glasses' mini and full maps; empty: OSM's public tiles. */
    val tileUrl: String = "",
)

object TileUrl {
    private val PLACEHOLDERS = listOf("{z}", "{x}", "{y}")

    /** Null when [url] is blank or a usable template. */
    fun problem(url: String): String? {
        val u = url.trim()
        if (u.isEmpty()) return null
        optionalHttpUrlProblem(u, "The tile URL")?.let { return it }
        val missing = PLACEHOLDERS.filter { it !in u }
        return if (missing.isEmpty()) null else "The tile URL needs ${missing.joinToString()}"
    }

    /**
     * OpenStreetMap's own tile servers allow light use only (tile usage policy, PLAN D14), and an empty URL uses
     * them; the glasses' map refreshes while walking, so say so.
     */
    fun policyWarning(url: String): String? =
        if (url.isBlank() || "tile.openstreetmap.org" in url.lowercase()) {
            "OpenStreetMap's public tiles allow light use only; use your own tile server for regular navigation"
        } else {
            null
        }
}
