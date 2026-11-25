package net.prototux.nothingeven.core.providers.http

import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readUTF8Line

/** Longest SSE line we accept; an OpenAI chunk is a few hundred bytes. */
private const val MAX_LINE = 1 shl 20

/**
 * Reads `text/event-stream` data: calls [onData] with each event's `data` (multi-line data joined with `\n`)
 * until the stream ends or [onData] returns false. Comments (`:`), `event:`, `id:` and `retry:` lines are
 * skipped: OpenAI-compatible servers only use `data`. Our own reader instead of Ktor's SSE plugin: the answer
 * comes on a POST, and a server that ignores `stream` answers with plain JSON on the same request.
 */
internal suspend fun ByteReadChannel.readSseData(onData: suspend (String) -> Boolean) {
    val data = StringBuilder()
    var pending = false
    while (true) {
        val line = readUTF8Line(MAX_LINE) ?: break
        when {
            line.isEmpty() -> {
                if (pending && !onData(data.toString())) return
                data.clear()
                pending = false
            }
            line.startsWith("data:") -> {
                if (pending) data.append('\n')
                data.append(line.removePrefix("data:").removePrefix(" "))
                pending = true
            }
        }
    }
    // A stream that ends without the blank line still delivers its last event.
    if (pending) onData(data.toString())
}
