package net.prototux.dotlens.core.device.notes

import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import net.prototux.dotlens.core.device.Port
import net.prototux.dotlens.core.device.PortKey
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.audio.Pcm16k

/** A note as the dashboard shows it. */
data class QuickNote(val title: String, val body: String)

/** Speech the wearer recorded into the glasses. [key] identifies the audio; [id] is only its place and is reused. */
data class Recording(val id: Int, val key: Long, val endedAt: Instant)

/**
 * Notes kept on the glasses themselves (G1): a few texts on the dashboard, and speech recorded without the phone.
 * The G2's notes app, which asks the phone for everything, is [NotePort].
 */
interface QuickNotePort : Port {
    /** How many notes the dashboard holds. */
    val slots: Int

    /** The recordings on the glasses, sent whenever the wearer has made one. */
    val recordings: Flow<List<Recording>>

    /** Fills [slot] (from 0); null empties it. */
    suspend fun show(slot: Int, note: QuickNote?): PortResult

    /** Null when the glasses did not answer. */
    suspend fun list(): List<Recording>?

    /** The audio of [recording], checked against its [Recording.key]; null when it did not arrive whole. */
    suspend fun fetch(recording: Recording): Pcm16k?

    suspend fun delete(recording: Recording): PortResult

    /** The screen of a note being dictated: open it, show the text so far, close it. */
    suspend fun startDictation(): PortResult
    suspend fun dictated(text: String, final: Boolean): PortResult
    suspend fun stopDictation(): PortResult

    companion object Key : PortKey<QuickNotePort>("quicknote")
}
