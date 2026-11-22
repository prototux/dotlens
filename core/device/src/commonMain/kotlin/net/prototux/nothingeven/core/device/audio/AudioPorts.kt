package net.prototux.nothingeven.core.device.audio

import kotlinx.coroutines.flow.Flow
import net.prototux.nothingeven.core.device.Port
import net.prototux.nothingeven.core.device.PortKey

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

/**
 * The glasses' microphone, found like any port (`driver.port(MicPort)`); absent when the glasses have none or the
 * build has no decoder for it.
 */
interface MicPort : Port {
    /** Switched on by the app (on the G2: EvenHub cmd 15, needs one of our pages up). */
    val hub: AudioIn

    /** Listens while the firmware streams by itself (native Even AI, Conversate); arms nothing. */
    val native: AudioIn

    companion object Key : PortKey<MicPort>("mic")
}
