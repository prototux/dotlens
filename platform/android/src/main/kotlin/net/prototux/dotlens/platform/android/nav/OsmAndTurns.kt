package net.prototux.nothingeven.platform.android.nav

import net.prototux.nothingeven.core.device.navigate.TurnSign
import net.prototux.nothingeven.core.features.navigate.NavUpdate

/**
 * OsmAnd's `TurnType` values (OsmAnd-java/src/main/java/net/osmand/router/TurnType.java, GPL-3.0) as our turn
 * icons, and its AIDL updates as [NavUpdate]s. OsmAnd sends `ADirectionInfo(-1, -1, false)` when it has no next
 * turn, which is also what it sends once navigation is over (`OsmandAidlApi.registerForNavigationUpdates`); off
 * route it sends `OFFR` with the deviation as the distance.
 */
object OsmAndTurns {
    const val C = 1
    const val TL = 2
    const val TSLL = 3
    const val TSHL = 4
    const val TR = 5
    const val TSLR = 6
    const val TSHR = 7
    const val KL = 8
    const val KR = 9
    const val TU = 10
    const val TRU = 11
    const val OFFR = 12
    const val RNDB = 13
    const val RNLB = 14

    /** Keep left/right have no icon of their own: the fork icons are the closest. */
    fun sign(turnType: Int): TurnSign? = when (turnType) {
        C -> TurnSign.Straight
        TL -> TurnSign.Left
        TSLL -> TurnSign.SlightLeft
        TSHL -> TurnSign.SharpLeft
        TR -> TurnSign.Right
        TSLR -> TurnSign.SlightRight
        TSHR -> TurnSign.SharpRight
        KL -> TurnSign.ForkLeft
        KR -> TurnSign.ForkRight
        TU -> TurnSign.UTurnCcw
        TRU -> TurnSign.UTurnCw
        RNDB -> TurnSign.RoundaboutCcw
        RNLB -> TurnSign.RoundaboutCw
        else -> null
    }
}

/**
 * Turns OsmAnd's stream of updates into guidance: a step per update, "recalculating" once per off-route spell,
 * [NavUpdate.Ended] once when the updates stop naming a turn. Not thread-safe; OsmAnd calls back on one binder
 * thread at a time per callback.
 */
class OsmAndGuidance {
    private var navigating = false
    private var offRoute = false

    fun update(distanceTo: Int, turnType: Int): NavUpdate? {
        if (turnType == OsmAndTurns.OFFR) {
            if (offRoute) return null
            offRoute = true
            navigating = true
            return NavUpdate.Rerouting
        }
        offRoute = false
        val sign = OsmAndTurns.sign(turnType)
        if (sign == null || distanceTo < 0) {
            if (!navigating) return null
            navigating = false
            return NavUpdate.Ended
        }
        navigating = true
        // OsmAnd's AIDL update carries no street name.
        return NavUpdate.Step(sign, distanceTo.toDouble(), road = "")
    }

    /** The connection to OsmAnd went away: whatever it was doing, we no longer know. */
    fun lost(): NavUpdate? = if (navigating || offRoute) NavUpdate.Ended.also { navigating = false; offRoute = false } else null
}
