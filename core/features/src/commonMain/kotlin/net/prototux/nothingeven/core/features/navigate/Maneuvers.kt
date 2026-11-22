package net.prototux.nothingeven.core.features.navigate

import net.prototux.nothingeven.core.device.navigate.TurnSign

/**
 * OSRM maneuver type and modifier (Valhalla's are mapped onto them) to the glasses' turn icon. Ported from
 * evenapp v1 `python/eveng2/protocol/native.py` `NAV_SIGNS` and `nav_sign`: an exact pair first, then the type
 * alone, then a turn with that modifier, else straight. Counter-clockwise roundabouts are the default; left-hand
 * traffic picks the clockwise icons.
 */
object Maneuvers {
    private val SIGNS: Map<Pair<String, String>, TurnSign> = mapOf(
        ("turn" to "left") to TurnSign.Left,
        ("turn" to "right") to TurnSign.Right,
        ("turn" to "slight left") to TurnSign.SlightLeft,
        ("turn" to "slight right") to TurnSign.SlightRight,
        ("turn" to "sharp left") to TurnSign.SharpLeft,
        ("turn" to "sharp right") to TurnSign.SharpRight,
        ("turn" to "uturn") to TurnSign.UTurnCcw,
        ("continue" to "straight") to TurnSign.Straight,
        ("continue" to "") to TurnSign.Straight,
        ("new name" to "") to TurnSign.Straight,
        ("depart" to "") to TurnSign.Depart,
        ("merge" to "") to TurnSign.Merge,
        ("merge" to "right") to TurnSign.MergeRight,
        ("merge" to "left") to TurnSign.MergeLeft,
        ("merge" to "slight right") to TurnSign.MergeRight,
        ("merge" to "slight left") to TurnSign.MergeLeft,
        ("on ramp" to "") to TurnSign.Merge,
        ("off ramp" to "") to TurnSign.Merge,
        ("fork" to "right") to TurnSign.ForkRight,
        ("fork" to "left") to TurnSign.ForkLeft,
        ("fork" to "slight right") to TurnSign.ForkRight,
        ("fork" to "slight left") to TurnSign.ForkLeft,
        ("roundabout" to "") to TurnSign.RoundaboutCcw,
        ("rotary" to "") to TurnSign.RoundaboutCcw,
        ("roundabout" to "right") to TurnSign.RoundaboutRightCcw,
        ("roundabout" to "left") to TurnSign.RoundaboutLeftCcw,
        ("roundabout" to "slight right") to TurnSign.RoundaboutSlightRightCcw,
        ("roundabout" to "slight left") to TurnSign.RoundaboutSlightLeftCcw,
        ("roundabout" to "sharp right") to TurnSign.RoundaboutSharpRightCcw,
        ("roundabout" to "sharp left") to TurnSign.RoundaboutSharpLeftCcw,
        ("roundabout" to "straight") to TurnSign.RoundaboutStraightCcw,
        ("roundabout" to "uturn") to TurnSign.RoundaboutUTurnCcw,
        ("exit roundabout" to "") to TurnSign.RoundaboutExitCcw,
        ("arrive" to "") to TurnSign.Straight,
        ("end of road" to "left") to TurnSign.Left,
        ("end of road" to "right") to TurnSign.Right,
    )

    fun sign(type: String, modifier: String, leftHandTraffic: Boolean = false): TurnSign {
        val t = type.trim().lowercase()
        val m = modifier.trim().lowercase()
        val sign = SIGNS[t to m] ?: SIGNS[t to ""] ?: SIGNS["turn" to m] ?: TurnSign.Straight
        return if (leftHandTraffic) sign.clockwise() else sign
    }
}
