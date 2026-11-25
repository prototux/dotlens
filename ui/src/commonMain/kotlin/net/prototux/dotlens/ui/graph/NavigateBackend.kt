package net.prototux.nothingeven.ui.graph

import kotlinx.coroutines.flow.StateFlow
import net.prototux.nothingeven.ui.model.NavSource

data class Place(val name: String, val address: String, val latitude: Double, val longitude: Double)

/** What the glasses show now. [etaMinutes] is null where the source has none (CoMaps). */
data class Guidance(
    val destination: Place,
    val source: NavSource,
    val instruction: String,
    val distanceMeters: Int? = null,
    val etaMinutes: Int? = null,
)

/** [ready]: usable right now; else [detail] says what is missing (not installed, access not granted). */
data class SourceStatus(val available: Boolean, val ready: Boolean, val detail: String)

/** Navigate: destination search, favourites and recent places, guidance through the picked source. */
interface NavigateBackend {
    /** The geocoder's matches for [query], nearest first when the position is known. */
    suspend fun search(query: String): Loaded<List<Place>>

    val favorites: StateFlow<List<Place>>

    /** Newest first. */
    val recent: StateFlow<List<Place>>

    suspend fun setFavorite(place: Place, favorite: Boolean): Outcome
    suspend fun clearRecent(): Outcome

    /** Starts guidance to [place] through the source in the settings, and adds it to [recent]. */
    suspend fun start(place: Place): Outcome
    suspend fun stop(): Outcome

    val guidance: StateFlow<Guidance?>

    /** Per source, whether this platform can use it and what setup it lacks. */
    val sources: StateFlow<Map<NavSource, SourceStatus>>

    /** Opens the screen where the user finishes [source]'s setup (the other app, notification access). */
    suspend fun openSetup(source: NavSource): Outcome
}
