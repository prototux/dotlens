package net.prototux.nothingeven.ui.graph

import kotlinx.coroutines.flow.Flow
import kotlin.time.Instant

/** One finished line of speech; [speaker] only with diarisation. */
data class CaptionLine(val at: Instant, val text: String, val speaker: String? = null)

data class TranscriptSummary(val id: Long, val startedAt: Instant, val title: String, val seconds: Int, val words: Int)

data class Transcript(val summary: TranscriptSummary, val lines: List<CaptionLine>)

/** Transcribe's history. Recording is started from the glasses. */
interface TranscribeBackend {
    /** False while this build keeps no transcripts of its own (they go to Notes only): the screen says so. */
    val keepsHistory: Boolean get() = true

    /** Newest first, at most [limit]; a blank [query] lists all, else transcripts containing it. */
    fun transcripts(query: String, limit: Int): Flow<List<TranscriptSummary>>

    /** Null when it is gone. */
    suspend fun transcript(id: Long): Transcript?
    suspend fun delete(id: Long): Outcome

    /** Writes the transcript as a note to the Notes back-end; [Outcome.Ok.detail] names the note. */
    suspend fun exportToNotes(id: Long): Outcome
}
