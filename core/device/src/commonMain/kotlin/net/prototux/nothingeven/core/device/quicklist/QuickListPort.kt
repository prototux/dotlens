package net.prototux.nothingeven.core.device.quicklist

import kotlinx.coroutines.flow.Flow
import net.prototux.nothingeven.core.device.Port
import net.prototux.nothingeven.core.device.PortKey
import net.prototux.nothingeven.core.device.PortResult
import kotlin.time.Instant

/** One QuickList row as the glasses show it. [uid] is the nonzero id the glasses echo in ticks. */
data class QuickListEntry(val uid: Int, val title: String, val done: Boolean, val reminder: Instant? = null)

/** The wearer ticked ([done]) or unticked a row on the glasses. */
data class QuickListTick(val uid: Int, val done: Boolean)

/**
 * The glasses' own checklist (G2: the QuickList dashboard tile and its expanded page). The device keeps the list
 * the phone pushed and reports ticks; it never adds or removes rows itself.
 */
interface QuickListPort : Port {
    /** Most rows the device keeps; [show] cuts the rest. */
    val capacity: Int

    /** Replaces the whole list in order; an empty list clears it. */
    suspend fun show(entries: List<QuickListEntry>): PortResult

    /** One row of the shown list changed (tick, rename). Rejected when [QuickListEntry.uid] is not shown. */
    suspend fun change(entry: QuickListEntry): PortResult

    /** Ticks made on the glasses, already applied to what the port considers shown. */
    val ticks: Flow<QuickListTick>

    companion object Key : PortKey<QuickListPort>("quickList")
}
