package net.prototux.nothingeven.core.providers.terminal

import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** One SSE event block: its `id:` (null when absent) and its `data:` lines joined with `\n`. */
internal data class SseFrame(val id: String?, val data: String)

/**
 * Reads `text/event-stream` lines one at a time. Unlike `http/Sse.kt` (OpenAI streams) it keeps the `id:`, which
 * even-terminal uses for replay de-duplication. Comments (`:ok`, `:heartbeat`) and `event:`/`retry:` are skipped.
 */
internal class SseParser {
    private var id: String? = null
    private val data = StringBuilder()
    private var pending = false

    /** The completed event when [line] is the blank line that ends one, else null. */
    fun line(line: String): SseFrame? {
        when {
            line.isEmpty() -> {
                val frame = if (pending) SseFrame(id, data.toString()) else null
                id = null
                data.clear()
                pending = false
                return frame
            }
            line.startsWith("data:") -> {
                if (pending) data.append('\n')
                data.append(line.removePrefix("data:").removePrefix(" "))
                pending = true
            }
            line.startsWith("id:") -> id = line.removePrefix("id:").trim()
        }
        return null
    }
}

/**
 * even-terminal's `/api/events` with the client rules of `docs/specs/even-terminal-api.md` §4: every connect asks
 * for the backlog (`needReplay=true`) and events already seen are dropped ([SeenEvents]), so a reconnect neither
 * loses nor repeats anything; any line (the server's `:heartbeat` comment every 15 s included) counts as
 * liveness, and [silence] without one means the stream is dead. A dead or failed stream is retried after
 * [BACKOFF] (reset once a connection delivers).
 */
internal class EventStream(
    /** Opens the stream once; ends when the server closes it, throws when it cannot connect. */
    private val connect: () -> Flow<String>,
    private val silence: Duration = SILENCE,
    private val sleep: suspend (Duration) -> Unit = { delay(it) },
) {
    fun items(): Flow<StreamItem> = channelFlow {
        val cursor = Cursor()
        while (true) {
            val why = try {
                readOnce(cursor)
            } catch (e: CancellationException) {
                throw e
            } catch (e: TerminalHttpException) {
                "HTTP ${e.status}"
            } catch (e: Exception) {
                e::class.simpleName ?: "error"
            }
            send(StreamItem.Down(why))
            sleep(BACKOFF[cursor.failures.coerceAtMost(BACKOFF.lastIndex)])
            cursor.failures++
        }
    }

    private class Cursor {
        val seen = SeenEvents()
        var failures = 0
    }

    /** One connection; returns why it ended. */
    private suspend fun ProducerScope<StreamItem>.readOnce(cursor: Cursor): String = coroutineScope {
        val lines = connect().produceIn(this)
        try {
            drain(lines, cursor)
        } finally {
            lines.cancel()
        }
    }

    private suspend fun ProducerScope<StreamItem>.drain(lines: ReceiveChannel<String>, cursor: Cursor): String {
        val parser = SseParser()
        var connected = false
        while (true) {
            val next = withTimeoutOrNull(silence) { lines.receiveCatching() } ?: return "no data for $silence"
            val line = next.getOrNull() ?: next.exceptionOrNull()?.let { throw it } ?: return "the server closed the stream"
            if (!connected) {
                connected = true
                cursor.failures = 0
                send(StreamItem.Connected)
            }
            val frame = parser.line(line) ?: continue
            val id = frame.id?.toLongOrNull()
            val event = TerminalEvents.parse(frame.data) ?: continue
            if (id != null && !cursor.seen.add(id, TerminalEvents.type(event), frame.data)) continue
            send(StreamItem.Event(id, event))
        }
    }

    companion object {
        /** The api doc's rule: three missed 15 s heartbeats. */
        val SILENCE: Duration = 45.seconds

        /** Ours: quick retries first, then once a minute. */
        val BACKOFF: List<Duration> = listOf(1.seconds, 2.seconds, 5.seconds, 10.seconds, 30.seconds, 60.seconds)
    }
}

/**
 * The events delivered so far, by (id, type, content hash). Ids are monotonic per session only within one server
 * run (api doc §4): after a restart they start over, so an id alone would drop the new run's events as replays
 * (verified against the real server by the even-terminal client session). A replay repeats id, type and content
 * exactly. The last [MAX] keys are kept: the server replays at most 500 messages per session.
 */
internal class SeenEvents {
    private data class Key(val id: Long, val type: String, val hash: Long)

    private val keys = LinkedHashSet<Key>()

    /** True for an event not seen yet (now remembered), false for a replay. */
    fun add(id: Long, type: String, data: String): Boolean {
        if (!keys.add(Key(id, type, fnv1a(data)))) return false
        if (keys.size > MAX) keys.remove(keys.first())
        return true
    }

    private companion object {
        const val MAX = 2048

        /** 64-bit FNV-1a over the UTF-16 units: stable across platforms, and 64 bits make a collision negligible. */
        fun fnv1a(s: String): Long {
            var h = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
            for (c in s) {
                h = h xor c.code.toLong()
                h *= 0x100000001b3L
            }
            return h
        }
    }
}

/** A non-2xx answer; [body] is the start of the server's error JSON. */
internal class TerminalHttpException(val status: Int, val body: String) : Exception("HTTP $status")
