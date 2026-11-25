package net.prototux.nothingeven.ui.providers

/**
 * `ProviderKind.name`s the app screens pick from (D41, D44). [CALDAV_ACCOUNT] is the shared account of D44, used by
 * Calendar, Notes and QuickList; the others are :core:providers' kind names.
 */
object ProviderKinds {
    const val CALDAV_ACCOUNT = "caldav_account"
    const val TERMINAL = "terminal"
    const val GEOCODER = "geocoder"
    const val ROUTER = "router"
    const val MAP_TILES = "map_tiles"

    /** D46: the Even login token and firmware signing key the Firmware screen's Even check uses. */
    const val EVEN_ACCOUNT = "even_account"

    /** Navigate's own routing (D28): place search, the route, the glasses' maps. */
    val NAVIGATE = listOf(GEOCODER, ROUTER, MAP_TILES)

    /**
     * Kinds the Providers screen always lists (D44): one the registry does not offer yet reads as "not available in
     * this version" instead of being left out, so the user sees where the account or server will go.
     */
    val ALWAYS_LISTED = listOf(CALDAV_ACCOUNT, TERMINAL) + NAVIGATE
}
