package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.prototux.nothingeven.core.device.FrameTrace
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.TracedFrame

/**
 * The opt-in frame trace (hardware test 1 lost its evidence to a 500-line log): the last [perLens] frames in
 * and out of each lens, for `frame-trace.jsonl` in the debug bundle. Off by default and in memory only, so it is
 * off again after a restart; turning it off drops what it held. Thread-safe.
 */
class FrameTraceBuffer(private val perLens: Int = PER_LENS) : FrameTrace {
    private val on = MutableStateFlow(false)
    private val frames = MutableStateFlow<Map<Lens, List<TracedFrame>>>(emptyMap())

    val isOn: StateFlow<Boolean> = on.asStateFlow()

    override val enabled: Boolean get() = on.value

    fun set(enabled: Boolean) {
        on.value = enabled
        if (!enabled) frames.value = emptyMap()
    }

    override fun record(frame: TracedFrame) {
        if (!on.value) return
        frames.update { m -> m + (frame.lens to (m[frame.lens].orEmpty() + frame).takeLast(perLens)) }
    }

    fun size(): Int = frames.value.values.sumOf { it.size }

    /** Oldest first across both lenses, one JSON object per line; null when nothing was traced. */
    fun jsonl(): String? {
        val all = frames.value.values.flatten().sortedBy { it.at }
        if (all.isEmpty()) return null
        return all.joinToString("") { line(it) + "\n" }
    }

    fun clear() {
        frames.value = emptyMap()
    }

    private fun line(f: TracedFrame): String = buildJsonObject {
        put("at", f.at.toString())
        put("lens", f.lens.name)
        put("dir", if (f.outgoing) "out" else "in")
        put("sid", f.sid)
        put("flags", f.flags)
        f.msgId?.let { put("msgId", it) }
        put("raw", f.raw.joinToString("") { b -> (b.toInt() and 0xff).toString(16).padStart(2, '0') })
    }.toString()

    companion object {
        const val PER_LENS = 3000
    }
}
