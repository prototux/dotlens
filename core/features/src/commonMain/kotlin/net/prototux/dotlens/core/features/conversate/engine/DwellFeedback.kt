package net.prototux.nothingeven.core.features.conversate.engine

import net.prototux.nothingeven.core.device.conversate.CueKind
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/**
 * What the wearer does with the cards (2.4.1 `ConversateTagTrackingData.durationTimeMs`, the "obvious next step"
 * of v1 docs/CONVERSATE.md §8): a card closed within [glance] counts as ignored. When most of the last [window]
 * cards of a kind were ignored, that kind is muted for [muteFor] after the last ignored one; then its history
 * starts over. Only the duration is read: `openType`/`closeType` values are undocumented. All numbers are ours.
 */
class DwellFeedback(
    private val glance: Duration = 1500.milliseconds,
    private val window: Int = 4,
    private val minCards: Int = 3,
    private val muteShare: Double = 0.75,
    private val muteFor: Duration = 5.minutes,
) {
    private class Seen(val at: Duration, val ignored: Boolean)

    private val history = mutableMapOf<CueKind, ArrayDeque<Seen>>()

    fun record(kind: CueKind, shown: Duration, at: Duration) {
        val h = history.getOrPut(kind) { ArrayDeque() }
        h.addLast(Seen(at, shown < glance))
        while (h.size > window) h.removeFirst()
    }

    fun muted(kind: CueKind, at: Duration): Boolean {
        val h = history[kind] ?: return false
        val lastIgnored = h.lastOrNull { it.ignored } ?: return false
        if (at - lastIgnored.at > muteFor) {
            h.clear()
            return false
        }
        return h.size >= minCards && h.count { it.ignored }.toDouble() / h.size >= muteShare
    }

    /** The kinds muted at [at], for the app's "why no cue?" line. */
    fun mutedKinds(at: Duration): Set<CueKind> = CueKind.entries.filterTo(mutableSetOf()) { muted(it, at) }
}
