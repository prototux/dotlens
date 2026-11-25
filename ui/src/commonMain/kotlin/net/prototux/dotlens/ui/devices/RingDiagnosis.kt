package net.prototux.nothingeven.ui.devices

import net.prototux.nothingeven.core.device.RingStatus
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.link.LinkState

/** Why the paired ring is or is not usable, in words the Devices screen shows. */
enum class RingDiagnosis(val summary: String, val advice: String?) {
    NotPaired("No ring paired", null),
    Connected("Connected", null),
    Connecting("Connecting", "If it stays like this, scan: the scan tells whether another app holds the ring."),

    /**
     * The ring serves one central (`RING.md` "One central at a time"); a held ring is assumed to stop
     * advertising, like an asleep one. Unverified on hardware.
     */
    HeldElsewhere(
        "Not advertising: another app holds the ring, or it is asleep",
        "Force-stop the official Even app (and any other app using the ring), then tap the ring to wake it.",
    ),
    Advertising("Advertising, not connected yet", "The ring is free and awake; the app connects to it on its next attempt."),
    Failed("Needs attention", "The ring link stopped with an error; forget the ring and pair it again."),
    ;

    companion object {
        /**
         * [seen] is what the last scan found about [ring]: true advertising, false not found by a finished scan,
         * null no finished scan yet (or one still running without it).
         */
        fun of(ring: BdAddr?, status: RingStatus?, seen: Boolean?): RingDiagnosis {
            if (ring == null) return NotPaired
            return when (status?.link) {
                LinkState.Ready, LinkState.Probing -> Connected
                LinkState.Error -> Failed
                else -> when (seen) {
                    true -> Advertising
                    false -> HeldElsewhere
                    null -> Connecting
                }
            }
        }

        /** Whether [scan] has seen [ring]: true once found, false only after a scan finished without it. */
        fun seenIn(scan: ScanUi, ring: BdAddr?): Boolean? {
            if (ring == null) return null
            val r = scan.results
            val found = (r.rings + r.other).any { it.addr == ring } ||
                r.glasses.any { it.left?.addr == ring || it.right?.addr == ring }
            return when {
                found -> true
                scan.finished -> false
                else -> null
            }
        }
    }
}
