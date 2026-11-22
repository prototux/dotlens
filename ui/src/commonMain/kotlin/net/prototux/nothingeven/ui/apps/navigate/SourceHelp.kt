package net.prototux.nothingeven.ui.apps.navigate

import net.prototux.nothingeven.ui.model.NavSource

/**
 * Setup steps per guidance source, from research nav_handoff.md (OsmAnd §4: AIDL `registerForNavigationUpdates`,
 * the per-app grant in OsmAnd; CoMaps §2: the navigation notification). Unverified on hardware: where OsmAnd
 * puts the grant depends on its version.
 */
internal object SourceHelp {
    fun steps(source: NavSource): List<String> = when (source) {
        NavSource.Own -> listOf(
            // D44: the servers are providers; the "Your servers" card on this screen opens Providers.
            "Set up the place search and the route planner in Providers (\"Set up in Providers\" under Your servers).",
            "Positions come from this phone's location (desktop: gpsd).",
        )
        NavSource.OsmAnd -> listOf(
            "Install OsmAnd (free or OsmAnd+).",
            "When OsmAnd asks, allow NothingEven to receive navigation updates (OsmAnd: Menu > Plugins; the place varies by version).",
            "Start navigation here or in OsmAnd; each turn goes to the glasses.",
        )
        NavSource.CoMaps -> listOf(
            "Install CoMaps.",
            "Give NothingEven notification access (the same access the Notifications screen needs).",
            "Start navigation in CoMaps; distance and street go to the glasses. CoMaps shows no arrival time.",
        )
    }
}
