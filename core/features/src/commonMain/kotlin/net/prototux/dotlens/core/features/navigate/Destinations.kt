package net.prototux.nothingeven.core.features.navigate

import net.prototux.nothingeven.core.device.navigate.Destination
import net.prototux.nothingeven.core.providers.nav.Place

/** Saves the recent destinations (`[navigation] recent` in config.toml); the app graph implements it on the ConfigStore. */
fun interface RecentStore {
    suspend fun save(recent: List<Pair<String, String>>)

    companion object {
        val None = RecentStore { }
    }
}

/**
 * The glasses' destination list: favourites, then the latest recents (v1: favourites + 8 recents, favourite
 * icon on the first). [targets] is what each entry of the last list sent stands for, so a pick by index finds it.
 */
class Destinations(favorites: List<Pair<String, String>>, recent: List<Pair<String, String>>) {
    private val entries: List<Pair<Destination, TripTarget>> =
        favorites.map { (name, dest) -> Destination(name, favorite = true) to TripTarget.of(name, dest) } +
            recent.take(MAX_RECENT_SHOWN).map { (name, dest) -> Destination(name, favorite = false) to TripTarget.of(name, dest) }

    val list: List<Destination> get() = entries.map { it.first }

    /** The entry at [index]; else a lookup of the [name] the glasses showed. */
    fun target(index: Int, name: String): TripTarget? =
        entries.getOrNull(index)?.second ?: name.takeIf { it.isNotBlank() }?.let { TripTarget.Query(it) }

    companion object {
        const val MAX_RECENT_SHOWN = 8
        const val MAX_RECENT_KEPT = 10

        /** [recent] with [place] first, by name, as `name=lat,lon` so the next trip needs no lookup (`=` would split the entry). */
        fun remember(recent: List<Pair<String, String>>, label: String, place: Place): List<Pair<String, String>> {
            val name = label.substringBefore(',').replace('=', ' ').trim().ifEmpty { place.name }.take(NAME_CHARS)
            val entry = name to "${place.position.lat},${place.position.lon}"
            return (listOf(entry) + recent.filter { it.first != name }).take(MAX_RECENT_KEPT)
        }

        /** v1 cut recents to 40 characters before the first comma (`r.split(",")[0][:40]`). */
        private const val NAME_CHARS = 40
    }
}
