package net.prototux.nothingeven.core.device.audio

import kotlinx.coroutines.flow.Flow

/** A microphone: the glasses' (decoded LC3) or the phone's/desktop's. */
interface AudioIn {
    /** Shown in settings and logs, e.g. "glasses" or "phone". */
    val name: String

    /**
     * Cold: collecting opens the source and cancelling closes it. Several collectors may run at once; each gets
     * every chunk from the moment it started. Fails with [AudioException] when the source cannot be opened.
     */
    fun capture(): Flow<Pcm16k>
}

/** The phone or desktop speaker; the G2 has none (PLAN §2.1). */
interface AudioOut {
    /**
     * Plays [pcm] and returns once it has been heard to the end, [stop] was called, or the caller was cancelled.
     * Calls are serialized: a second [play] waits for the first.
     */
    suspend fun play(pcm: Flow<PcmChunk>)

    /** Silences the current playback at once; queued audio is dropped. Safe from any thread. */
    fun stop()
}
