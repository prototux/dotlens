package net.prototux.nothingeven.core.providers.nav

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import net.prototux.nothingeven.core.providers.http.num
import net.prototux.nothingeven.core.providers.http.obj
import net.prototux.nothingeven.core.providers.http.str

/**
 * A line-oriented TCP connection: sends [hello], then emits every line the server writes. gpsd needs one, and
 * sockets may only be opened in :core:net (architecture test), so the platform passes it in.
 */
fun interface LineConnection {
    fun lines(host: String, port: Int, hello: String): Flow<String>
}

/**
 * Positions from a gpsd daemon (gpsd.gitlab.io/gpsd/gpsd_json.html): `?WATCH={"enable":true,"json":true}` then
 * TPV reports. Ported from evenapp v1 `backends/routing.py` `gpsd_positions`; v1 ignored the fix mode, this
 * drops reports without a 2D fix (`mode` < 2).
 */
class GpsdPositions(private val host: String, private val port: Int, private val connection: LineConnection) : PositionSource {
    override fun fixes(): Flow<Fix> = connection.lines(host, port, WATCH).mapNotNull(::parseTpv)

    companion object {
        const val DEFAULT_PORT = 2947
        const val WATCH = "?WATCH={\"enable\":true,\"json\":true};\n"

        /** A TPV report with a 2D or 3D fix as a [Fix]; null for any other line. */
        fun parseTpv(line: String): Fix? {
            val o = try {
                Json.parseToJsonElement(line).obj()
            } catch (_: SerializationException) {
                null
            } ?: return null
            if (o["class"].str() != "TPV") return null
            if ((o["mode"].num() ?: 0.0) < MODE_2D) return null
            val lat = o["lat"].num() ?: return null
            val lon = o["lon"].num() ?: return null
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
            return Fix(LatLon(lat, lon), speed = o["speed"].num(), bearing = o["track"].num(), accuracy = o["eph"].num())
        }

        private const val MODE_2D = 2.0
    }
}
