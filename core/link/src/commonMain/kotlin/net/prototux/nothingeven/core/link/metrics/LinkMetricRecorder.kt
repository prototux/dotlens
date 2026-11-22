package net.prototux.nothingeven.core.link.metrics

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import net.prototux.nothingeven.core.link.LinkMetric
import kotlin.time.Clock

/**
 * Takes [LinkMetric]s from a driver's link actor without ever blocking it, stamps them with [clock] (wall time,
 * so lines line up with other logs) and encodes them with [LinkMetricJson]; [drainTo] hands them to a file in
 * batches. If the writer falls [capacity] lines behind (a stalled disk), the oldest lines are dropped: the link
 * matters more than its statistics.
 */
class LinkMetricRecorder(
    private val clock: Clock = Clock.System,
    capacity: Int = DEFAULT_CAPACITY,
) {
    private val lines = Channel<String>(capacity, BufferOverflow.DROP_OLDEST)

    /** Safe from any thread; returns at once. */
    fun record(device: String, metric: LinkMetric) {
        lines.trySend(LinkMetricJson.line(clock.now(), device, metric))
    }

    /** A sink for one device, the shape `G2DriverConfig.metrics` takes. */
    fun sink(device: String): (LinkMetric) -> Unit = { record(device, it) }

    /** Writes lines in arrival order, every waiting line in one [write] call; runs until cancelled. */
    suspend fun drainTo(write: suspend (List<String>) -> Unit) {
        for (first in lines) {
            val batch = mutableListOf(first)
            while (batch.size < MAX_BATCH) batch += lines.tryReceive().getOrNull() ?: break
            write(batch)
        }
    }

    companion object {
        /** Ours: minutes of metrics at the H2 rates (a few per second at most). */
        const val DEFAULT_CAPACITY = 4096
        private const val MAX_BATCH = 256
    }
}
