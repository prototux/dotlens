package net.prototux.nothingeven.core.providers.nav

import net.prototux.nothingeven.core.providers.Provider
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.ProviderResult

/** A destination: what the user sees ([name]) and where it is. */
data class Place(val name: String, val position: LatLon)

/** Address search for Navigate (Nominatim). */
interface GeocoderProvider : Provider {
    /** Best matches first; [near] biases the search towards the user's position. Empty: nothing found. */
    suspend fun search(query: String, near: LatLon? = null, limit: Int = 5): ProviderResult<List<Place>>

    companion object Kind : ProviderKind<GeocoderProvider>("geocoder")
}
