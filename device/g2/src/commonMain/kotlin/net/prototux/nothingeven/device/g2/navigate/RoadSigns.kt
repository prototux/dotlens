package net.prototux.nothingeven.device.g2.navigate

import net.prototux.nothingeven.core.device.navigate.TurnSign

/**
 * `basic_info_msg.directionSignIndex` per turn icon: the firmware's `NavigateRoadSignType` numbering as v1 read
 * it from the official app's `even_connect` pbenum (ported from evenapp v1 `python/eveng2/protocol/native.py`
 * `NAV_ROAD_SIGNS`). `PROTOCOL_NATIVE.md` §7 says the firmware maps codes 0..35 to icons and that the
 * code-to-maneuver table is not confirmed on hardware: [code]'s offset (`[navigation] sign_offset`, v1) shifts
 * the whole table if a capture shows it is off by one. Unverified on hardware.
 */
object RoadSigns {
    /** v1 clamps to this; 0, 1 and out-of-range codes show the default icon (§7, `FUN_00588388`). */
    const val MAX_CODE = 34

    private val CODES: Map<TurnSign, Int> = mapOf(
        TurnSign.Depart to 0,
        TurnSign.Straight to 1,
        TurnSign.Right to 2,
        TurnSign.Left to 3,
        TurnSign.SlightRight to 4,
        TurnSign.SlightLeft to 5,
        TurnSign.SharpRight to 6,
        TurnSign.SharpLeft to 7,
        TurnSign.UTurnCcw to 8,
        TurnSign.UTurnCw to 9,
        TurnSign.Merge to 10,
        TurnSign.RoundaboutSharpRightCcw to 11,
        TurnSign.RoundaboutSharpRightCw to 12,
        TurnSign.RoundaboutRightCcw to 13,
        TurnSign.RoundaboutRightCw to 14,
        TurnSign.RoundaboutSlightRightCcw to 15,
        TurnSign.RoundaboutSlightRightCw to 16,
        TurnSign.RoundaboutStraightCcw to 17,
        TurnSign.RoundaboutStraightCw to 18,
        TurnSign.RoundaboutSlightLeftCcw to 19,
        TurnSign.RoundaboutSlightLeftCw to 20,
        TurnSign.RoundaboutLeftCcw to 21,
        TurnSign.RoundaboutLeftCw to 22,
        TurnSign.RoundaboutSharpLeftCcw to 23,
        TurnSign.RoundaboutSharpLeftCw to 24,
        TurnSign.RoundaboutUTurnCcw to 25,
        TurnSign.RoundaboutUTurnCw to 26,
        TurnSign.RoundaboutCcw to 27,
        TurnSign.RoundaboutCw to 28,
        TurnSign.RoundaboutExitCcw to 29,
        TurnSign.RoundaboutExitCw to 30,
        TurnSign.MergeRight to 31,
        TurnSign.MergeLeft to 32,
        TurnSign.ForkRight to 33,
        TurnSign.ForkLeft to 34,
    )

    init {
        check(CODES.keys == TurnSign.entries.toSet()) { "RoadSigns misses ${TurnSign.entries - CODES.keys}" }
    }

    fun code(sign: TurnSign, offset: Int = 0): Int = (CODES.getValue(sign) + offset).coerceIn(0, MAX_CODE)
}
