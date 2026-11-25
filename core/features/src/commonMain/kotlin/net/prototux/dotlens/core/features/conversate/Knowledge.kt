package net.prototux.nothingeven.core.features.conversate

import net.prototux.nothingeven.core.data.db.conversate.KbKind
import net.prototux.nothingeven.core.data.db.conversate.KnowledgeBase
import kotlin.time.Instant

/** A knowledge-base passage a cue may quote; [citation] is what the app shows next to the card. */
data class KbSnippet(val docId: Long, val citation: String, val text: String)

/** A prep note the wearer can pick on the glasses. */
data class PrepNoteDoc(val docId: Long, val title: String, val body: String)

/**
 * What Conversate reads from and adds to the local knowledge base. [DbKnowledge] is the database; tests use a
 * fake. Calls may throw (an SQL error): the session logs it and goes on without the knowledge base.
 */
interface KnowledgeSource {
    suspend fun search(query: String, limit: Int): List<KbSnippet>

    /** Newest first. */
    suspend fun prepNotes(limit: Int): List<PrepNoteDoc>

    /** A finished session becomes searchable for the next ones. */
    suspend fun remember(sessionId: Long, title: String, body: String, at: Instant)
}

class DbKnowledge(private val kb: KnowledgeBase) : KnowledgeSource {
    override suspend fun search(query: String, limit: Int): List<KbSnippet> =
        kb.search(query, limit).map { KbSnippet(it.docId, it.citation, it.snippet) }

    override suspend fun prepNotes(limit: Int): List<PrepNoteDoc> =
        kb.docs(KbKind.PrepNote, limit.toLong()).map { PrepNoteDoc(it.id, it.title, it.body) }

    override suspend fun remember(sessionId: Long, title: String, body: String, at: Instant) {
        kb.upsert(KbKind.Session, "$SESSION_SOURCE$sessionId", title, body, at)
    }

    companion object {
        /** `kb_doc.source` of a saved session. */
        const val SESSION_SOURCE = "conversate_session:"
    }
}
