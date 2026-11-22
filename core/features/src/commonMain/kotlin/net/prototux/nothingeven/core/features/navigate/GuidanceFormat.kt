package net.prototux.nothingeven.core.features.navigate

import net.prototux.nothingeven.core.device.navigate.Guidance
import net.prototux.nothingeven.core.features.evenai.LocalTime
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.time.Duration
import kotlin.time.Instant

/**
 * The glasses' guidance lines, units included (the firmware shows them as sent). Ported from evenapp v1
 * `native/navigation.py` (`fmt_dist`, `fmt_dur`, the 10 m rounding of the distance to the turn, "ETA HH:MM",
 * the speed line). An unknown value is an empty line.
 */
class GuidanceFormat(private val imperial: Boolean, private val local: LocalTime) {
    fun guidance(s: NavUpdate.Step, now: Instant, workMethod: Int): Guidance = Guidance(
        sign = s.sign,
        distance = s.distanceText ?: distance((s.toTurn / 10).roundToLong() * 10.0),
        road = s.road,
        remainingTime = s.timeLeft?.let(::duration).orEmpty(),
        remainingDistance = s.remaining?.let(::distance).orEmpty(),
        eta = s.timeLeft?.let { local.clock(now + it) }.orEmpty(),
        speed = s.speed?.let(::speed).orEmpty(),
        workMethod = workMethod,
    )

    fun distance(m: Double): String =
        if (imperial) {
            val ft = m * FEET_PER_METRE
            if (ft < 1000) "${ft.roundToInt()} ft" else "${tenths(m / METRES_PER_MILE)} mi"
        } else {
            if (m < 1000) "${m.roundToInt()} m" else "${tenths(m / 1000)} km"
        }

    fun duration(d: Duration): String {
        val min = (d.inWholeSeconds / 60.0).roundToInt()
        return if (min < 60) "$min min" else "${min / 60} h ${min % 60} min"
    }

    fun speed(mps: Double): String = if (imperial) "${tenths(mps * MPH_PER_MPS)} mph" else "${tenths(mps * KMH_PER_MPS)} km/h"

    /** One decimal, a dot, whatever the platform locale (v1 used `Locale.US`). */
    private fun tenths(v: Double): String {
        val t = (v * 10).roundToLong()
        return "${t / 10}.${kotlin.math.abs(t % 10)}"
    }

    private companion object {
        const val FEET_PER_METRE = 3.28084
        const val METRES_PER_MILE = 1609.34
        const val MPH_PER_MPS = 2.237
        const val KMH_PER_MPS = 3.6
    }
}
