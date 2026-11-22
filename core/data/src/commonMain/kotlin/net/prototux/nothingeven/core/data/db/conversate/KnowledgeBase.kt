package net.prototux.nothingeven.core.data.db.conversate

import app.cash.sqldelight.db.SqlDriver
import kotlinx.coroutines.withContext
import net.prototux.nothingeven.core.data.db.NeDatabase
import net.prototux.nothingeven.core.data.db.instant
import kotlin.coroutines.CoroutineContext
import kotlin.time.Instant

/** What a knowledge-base document is; the column value of `kb_doc.kind`. */
enum class KbKind(val column: String) {
    PrepNote("prep_note"), Session("session"), File("file");

    companion object {
        fun of(column: String): KbKind = entries.firstOrNull { it.column == column }
            ?: error("kb_doc.kind '$column' is not one of ${entries.map { it.column }}")
    }
}

data class KbDoc(
    val id: Long,
    val kind: KbKind,
    val title: String,
    val source: String,
    val body: String,
    val createdAt: Instant,
    val updatedAt: Instant,
)

/** One search result: a chunk of a document, with what a citation needs. [ord] counts from 0. */
data class KbHit(
    val docId: Long,
    val chunkId: Long,
    val ord: Int,
    val kind: KbKind,
    val title: String,
    val source: String,
    val heading: String,
    val snippet: String,
    val score: Double,
) {
    /** "Pricing notes §2" or "Pricing notes › Discounts §2". */
    val citation: String get() = (if (heading.isBlank()) title else "$title › $heading") + " §${ord + 1}"
}

/**
 * The local knowledge base (D7 `kb_doc`, `kb_chunk`; 2.4.1's Knowledge Base without Even's cloud): prep notes,
 * past Conversate sessions and the user's text or Markdown files, cut into chunks and searched through
 * [KbIndex]. Ranking and snippets are local ([KbText]). Nothing here leaves the device.
 */
class KnowledgeBase internal constructor(
    private val db: NeDatabase,
    driver: SqlDriver,
    private val io: CoroutineContext,
) {
    private val index = KbIndex(driver)

    /** After a restore: the search index follows the restored chunks. */
    internal suspend fun reindex() = withContext(io) { index.rebuild() }

    /** Returns the new document's id. */
    suspend fun add(kind: KbKind, title: String, body: String, at: Instant, source: String = ""): Long = withContext(io) {
        db.kbDocQueries.transactionWithResult {
            db.kbDocQueries.insert(kind.column, title, source, body, at.toEpochMilliseconds(), at.toEpochMilliseconds())
            val id = db.kbDocQueries.lastInsertedId().executeAsOne()
            writeChunks(id, body)
            id
        }
    }

    /** Re-imports a file or re-saves a session: replaces the document of [kind] from [source], or adds it. */
    suspend fun upsert(kind: KbKind, source: String, title: String, body: String, at: Instant): Long = withContext(io) {
        db.kbDocQueries.transactionWithResult {
            val existing = db.kbDocQueries.bySource(kind.column, source).executeAsOneOrNull()
            if (existing == null) {
                db.kbDocQueries.insert(kind.column, title, source, body, at.toEpochMilliseconds(), at.toEpochMilliseconds())
                db.kbDocQueries.lastInsertedId().executeAsOne().also { writeChunks(it, body) }
            } else {
                replace(existing.id, title, source, body, at)
                existing.id
            }
        }
    }

    suspend fun update(id: Long, title: String, body: String, at: Instant, source: String = "") {
        withContext(io) { db.kbDocQueries.transaction { replace(id, title, source, body, at) } }
    }

    /** Deletes the document, its chunks (foreign key cascade) and their index entries. */
    suspend fun delete(id: Long) {
        withContext(io) {
            db.kbDocQueries.transaction {
                index.remove(db.kbChunkQueries.idsByDoc(id).executeAsList())
                db.kbDocQueries.delete(id)
            }
        }
    }

    suspend fun doc(id: Long): KbDoc? = withContext(io) { db.kbDocQueries.byId(id, ::doc).executeAsOneOrNull() }

    /** Newest first. */
    suspend fun docs(kind: KbKind, limit: Long = Long.MAX_VALUE): List<KbDoc> =
        withContext(io) { db.kbDocQueries.byKind(kind.column, limit, ::doc).executeAsList() }

    /** The best [limit] chunks for [query] among [kinds]; empty when no term of it is in the knowledge base. */
    suspend fun search(query: String, limit: Int, kinds: Set<KbKind> = KbKind.entries.toSet()): List<KbHit> = withContext(io) {
        val terms = KbText.terms(query)
        if (terms.isEmpty() || limit <= 0 || kinds.isEmpty()) return@withContext emptyList()
        val columns = kinds.map { it.column }
        val ids = index.match(terms, limit * CANDIDATES_PER_HIT)
        val rows = if (ids == null) {
            db.kbChunkQueries.kbChunksOfKinds(columns, ::hit).executeAsList()
        } else if (ids.isEmpty()) {
            emptyList()
        } else {
            db.kbChunkQueries.kbChunkWithDoc(ids, ::hit).executeAsList().filter { it.kind.column in columns }
        }
        rows.map { it.copy(score = KbText.score(it.heading + " " + it.snippet, terms), snippet = KbText.snippet(it.snippet, terms)) }
            .filter { it.score > 0.0 }
            .sortedWith(compareByDescending<KbHit> { it.score }.thenBy { it.chunkId })
            .take(limit)
    }

    /** Index work runs inside the caller's transaction. */
    private fun replace(id: Long, title: String, source: String, body: String, at: Instant) {
        index.remove(db.kbChunkQueries.idsByDoc(id).executeAsList())
        db.kbChunkQueries.deleteByDoc(id)
        db.kbDocQueries.update(title, source, body, at.toEpochMilliseconds(), id)
        writeChunks(id, body)
    }

    private fun writeChunks(docId: Long, body: String) {
        // Opened before the first chunk row: a first-time index copies the existing chunks, never this one twice.
        index.module()
        for ((ord, piece) in KbText.chunks(body).withIndex()) {
            db.kbChunkQueries.insert(docId, ord.toLong(), piece.heading, piece.text)
            index.add(db.kbChunkQueries.lastInsertedId().executeAsOne(), piece.heading + " " + piece.text)
        }
    }

    /** The whole chunk text rides in [KbHit.snippet] until [search] cuts it. */
    @Suppress("LongParameterList")
    private fun hit(id: Long, docId: Long, ord: Long, heading: String, text: String, kind: String, title: String, source: String) =
        KbHit(docId, id, ord.toInt(), KbKind.of(kind), title, source, heading, text, 0.0)

    @Suppress("LongParameterList")
    private fun doc(id: Long, kind: String, title: String, source: String, body: String, created: Long, updated: Long) =
        KbDoc(id, KbKind.of(kind), title, source, body, instant(created), instant(updated))

    private companion object {
        /** Candidates fetched per wanted hit, so the local ranking has something to choose from. */
        const val CANDIDATES_PER_HIT = 5
    }
}
