package net.prototux.nothingeven.core.sim.navigate

/** One BASIC_INFO as the glasses show it (`basic_info_msg`); [sign] is the raw `directionSignIndex`. */
data class SimGuidance(
    val sign: Int,
    val distance: String,
    val road: String,
    val remainingTime: String,
    val remainingDistance: String,
    val eta: String,
    val speed: String,
    val method: Int,
)

/** A map the glasses finished receiving, read from its BMP header. */
data class SimMap(val width: Int, val height: Int, val bitsPerPixel: Int, val bytes: Int, val rotation: Int = 0, val fragments: Int = 1)

/**
 * The simulated Navigate screen: whether it is open, the destination list on offer, what it shows, how often
 * the phone said "recalculating", and which modelled rules the phone broke ([problems]).
 */
data class NavigateView(
    val open: Boolean = false,
    val destinations: List<String> = emptyList(),
    val favorites: List<Boolean> = emptyList(),
    val noDestinations: Int = 0,
    val guidance: SimGuidance? = null,
    val guidanceFrames: Int = 0,
    val miniMap: SimMap? = null,
    val overview: SimMap? = null,
    val recalculations: Int = 0,
    val arrived: Boolean = false,
    val errors: List<String> = emptyList(),
    val heartbeats: Int = 0,
    val exits: Int = 0,
    val problems: List<String> = emptyList(),
)
