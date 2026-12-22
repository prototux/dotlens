package net.prototux.dotlens.core.device.navigate

import kotlinx.coroutines.flow.Flow
import net.prototux.dotlens.core.device.Port
import net.prototux.dotlens.core.device.PortKey
import net.prototux.dotlens.core.device.PortResult

/**
 * The glasses' own turn-by-turn screen (G2 Navigate, SID 8). The phone does the routing and sends preformatted
 * lines; the glasses draw the turn icon, the texts and optional maps. [requests] carries what the wearer does on
 * the glasses (open Navigate from the menu, pick a destination, leave).
 *
 * Lives in :core:device like `MenuPort` so the Navigate feature can use it without depending on :device:g2.
 */
interface NavigationPort : Port {
    val requests: Flow<NavigationRequest>

    /** Pixel size of the small map next to the turn icon, and of the full-screen overview map. */
    val miniMapSize: MapSize
    val overviewMapSize: MapSize

    /** False: the phone has to draw the small map heading-up. */
    val turnsMap: Boolean get() = true

    /** Opens the navigation screen; the session stays open until [stop] or [NavigationRequest.Exited]. */
    suspend fun start(): PortResult

    suspend fun guidance(g: Guidance): PortResult

    /** [rotationDeg]: how far the glasses turn the map, clockwise; 0 when the phone drew it heading-up. */
    suspend fun miniMap(map: Gray4Image, rotationDeg: Int): PortResult

    suspend fun overviewMap(map: Gray4Image): PortResult

    /** "Recalculating" while the phone looks for a new route. */
    suspend fun recalculating(): PortResult

    suspend fun arrived(): PortResult

    /** A one-line error on the navigation screen ("Destination not found"). */
    suspend fun error(message: String): PortResult

    /** Answers [NavigationRequest.DestinationsWanted]; an empty list says there is nothing to offer. */
    suspend fun destinations(list: List<Destination>): PortResult

    /** Closes the navigation screen. Sent even when no session is known: the glasses may hold one we lost. */
    suspend fun stop(): PortResult

    companion object Key : PortKey<NavigationPort>("navigation")
}

data class MapSize(val width: Int, val height: Int)

/**
 * One guidance screen. Every text is shown as given (units included) and cut to the glasses' slot size.
 * [workMethod] is the glasses' travel-mode code, passed through: its values are not decoded yet.
 */
data class Guidance(
    val sign: TurnSign,
    /** To the next maneuver, e.g. "120 m". */
    val distance: String,
    /** The instruction or the next street. */
    val road: String,
    val remainingTime: String,
    val remainingDistance: String,
    val eta: String,
    val speed: String = "",
    val workMethod: Int = 1,
)

/** An entry of the glasses' destination list; [favorite] picks the favourite icon. */
data class Destination(val name: String, val favorite: Boolean)

sealed interface NavigationRequest {
    /** The wearer opened Navigate from the menu: answer with [NavigationPort.destinations]. */
    data object DestinationsWanted : NavigationRequest

    /** [index] into the last list sent; [name] as the glasses show it. */
    data class DestinationPicked(val index: Int, val name: String) : NavigationRequest

    /** The wearer left Navigate (or ended the session) on the glasses. */
    data object Exited : NavigationRequest

    /** The glasses' compass changed; the unit of [index] is not decoded yet. */
    data class Compass(val index: Int) : NavigationRequest

    data class ViewChanged(val index: Int) : NavigationRequest

    /** 2.4.1: the wearer asked for another travel mode; [method] is the glasses' code. */
    data class TravelModeWanted(val method: Int) : NavigationRequest
}

/**
 * Turn icons, one per entry of the G2 firmware's road-sign table, in its order (evenapp v1
 * `protocol/native.py` `NAV_ROAD_SIGNS`). `Ccw` variants are for right-hand traffic (counter-clockwise
 * roundabouts), `Cw` for left-hand traffic.
 */
enum class TurnSign {
    Depart, Straight, Right, Left, SlightRight, SlightLeft, SharpRight, SharpLeft,
    UTurnCcw, UTurnCw, Merge,
    RoundaboutSharpRightCcw, RoundaboutSharpRightCw, RoundaboutRightCcw, RoundaboutRightCw,
    RoundaboutSlightRightCcw, RoundaboutSlightRightCw, RoundaboutStraightCcw, RoundaboutStraightCw,
    RoundaboutSlightLeftCcw, RoundaboutSlightLeftCw, RoundaboutLeftCcw, RoundaboutLeftCw,
    RoundaboutSharpLeftCcw, RoundaboutSharpLeftCw, RoundaboutUTurnCcw, RoundaboutUTurnCw,
    RoundaboutCcw, RoundaboutCw, RoundaboutExitCcw, RoundaboutExitCw,
    MergeRight, MergeLeft, ForkRight, ForkLeft,
    ;

    /** The left-hand-traffic variant of a counter-clockwise sign; other signs are returned unchanged. */
    fun clockwise(): TurnSign = if (name.endsWith("Ccw")) valueOf(name.removeSuffix("Ccw") + "Cw") else this
}

/** A 16-level grayscale picture, row-major and top-down: one level 0 (black) .. 15 (white) per pixel. */
class Gray4Image(val width: Int, val height: Int, val levels: ByteArray) {
    init {
        require(width > 0 && height > 0) { "empty image ${width}x$height" }
        require(levels.size == width * height) { "${levels.size} levels for ${width}x$height" }
    }

    operator fun get(x: Int, y: Int): Int = levels[y * width + x].toInt()

    override fun toString(): String = "Gray4Image(${width}x$height)"
}
