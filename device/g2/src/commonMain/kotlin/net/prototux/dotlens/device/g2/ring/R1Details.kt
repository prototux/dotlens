package net.prototux.nothingeven.device.g2.ring

import net.prototux.nothingeven.core.link.CharId

/** Why the ring is or is not answering, for the in-app diagnosis (PLAN §7 risk 4). */
sealed interface RingDiagnosis {
    data object NotTried : RingDiagnosis

    data object NotPaired : RingDiagnosis

    /** Connected and the ring answers commands. */
    data object Online : RingDiagnosis

    /**
     * The cached address did not connect: the ring is asleep (it wakes on motion or a tap), out of range, or
     * connected to another phone, which also stops its advertising (`RING.md`). These cannot be told apart.
     */
    data class Unreachable(val detail: String) : RingDiagnosis

    /**
     * Connected, but the ring did not answer pairAuth. Hardware test 1 showed this with our own malformed
     * requests, so it says nothing about another app holding the ring; the session is retried.
     */
    data object NoAnswer : RingDiagnosis

    /** Bluetooth off, no adapter, or permission denied. */
    data class AdapterUnavailable(val detail: String) : RingDiagnosis

    /** The paired address has no R1 command channel: not an R1, or another firmware. Not retried. */
    data class NoCommandChannel(val missing: Set<CharId>) : RingDiagnosis
}

/** What the R1 reports beyond [net.prototux.nothingeven.core.device.RingStatus] (Device Information `2a24`-`2a28`). */
data class R1Details(
    val model: String? = null,
    val serial: String? = null,
    val hardware: String? = null,
    val software: String? = null,
    val diagnosis: RingDiagnosis = RingDiagnosis.NotTried,
)
