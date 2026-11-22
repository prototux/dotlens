package net.prototux.nothingeven.core.device.audio

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

/**
 * [primary] (the glasses), switching to [fallback] (the phone or desktop mic) for the rest of a capture when
 * [primary] sends nothing within [grace] or fails before its first chunk. A failure after audio has flowed is
 * the caller's. Ported from evenapp v1 `android/…/native/NativeAudioSource.kt`.
 */
class FallbackAudioIn(
    private val primary: AudioIn,
    private val fallback: AudioIn,
    private val grace: Duration = GRACE,
    private val onFallback: (reason: String) -> Unit = {},
) : AudioIn {
    override val name: String get() = "${primary.name}, else ${fallback.name}"

    override fun capture(): Flow<Pcm16k> = channelFlow {
        val started = CompletableDeferred<Unit>()
        val failed = CompletableDeferred<String>()
        val first = launch {
            try {
                primary.capture().collect {
                    started.complete(Unit)
                    send(it)
                }
            } catch (e: AudioException) {
                if (started.isCompleted) throw e
                failed.complete("${primary.name} failed: ${e.message}")
            }
        }
        val reason = withTimeoutOrNull(grace) {
            select<String?> {
                started.onAwait { null }
                failed.onAwait { it }
            }
        } ?: if (started.isCompleted) null else "no audio from ${primary.name} within $grace"
        if (reason == null) return@channelFlow
        first.cancelAndJoin()
        onFallback(reason)
        fallback.capture().collect { send(it) }
    }

    companion object {
        /** v1's `graceMs`: the native stream starts within it when the firmware opens the mic. Ours, unmeasured. */
        val GRACE: Duration = 2.seconds
    }
}
