package net.prototux.nothingeven.core.features.terminal

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.terminal.TerminalUpdate

/**
 * Updates waiting for the glasses, which take one frame per ack. A newer upsert of a queued content item takes the
 * older one's place, so a fast token stream or a replayed backlog costs one frame per item, not one per token; a
 * newer state or thinking word of a session drops the queued one and goes last, so the final state stays last.
 */
internal class UpdateQueue {
    private val lock = Mutex()
    private val items = ArrayList<TerminalUpdate>()
    private val signal = Channel<Unit>(Channel.CONFLATED)

    suspend fun offer(updates: List<TerminalUpdate>) {
        if (updates.isEmpty()) return
        lock.withLock { updates.forEach(::merge) }
        signal.trySend(Unit)
    }

    suspend fun clear() = lock.withLock { items.clear() }

    /** Sends queued updates in order, forever; a failed send is reported and dropped (the glasses may be gone). */
    suspend fun drain(send: suspend (TerminalUpdate) -> PortResult, failed: (TerminalUpdate, PortResult) -> Unit) {
        for (ignored in signal) {
            while (true) {
                val next = lock.withLock { items.removeFirstOrNull() } ?: break
                val r = send(next)
                if (r != PortResult.Ok) failed(next, r)
            }
        }
    }

    private fun merge(u: TerminalUpdate) {
        when (u) {
            is TerminalUpdate.Upsert -> {
                val i = items.indexOfFirst { it is TerminalUpdate.Upsert && it.session == u.session && it.content == u.content }
                if (i >= 0) items[i] = u else items += u
            }
            is TerminalUpdate.State -> {
                items.removeAll { it is TerminalUpdate.State && it.session == u.session }
                items += u
            }
            is TerminalUpdate.ThinkingWord -> {
                items.removeAll { it is TerminalUpdate.ThinkingWord && it.session == u.session }
                items += u
            }
            else -> items += u
        }
    }
}
