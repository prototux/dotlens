package net.prototux.nothingeven.core.data.db

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.UnknownFrame
import net.prototux.nothingeven.core.device.UnknownLog

/**
 * [UnknownLog] in the D7 `unknown_frame` table, capped at [capBytes] of raw frames (decision D23: local only,
 * capped, exported on request); the oldest frames go first. The frames can hold transcripts, so the config
 * export ([DatabaseDump]) leaves this table out. A failed write is reported through [log] and dropped, so a
 * full disk cannot stall the link.
 */
class DbUnknownLog internal constructor(
    private val db: NeDatabase,
    private val io: CoroutineContext,
    private val capBytes: Long = DEFAULT_CAP_BYTES,
    private val log: (String) -> Unit = {},
) : UnknownLog {
    private val mutex = Mutex()

    /** Raw bytes stored, read once from the table and then kept in step. */
    private var stored: Long? = null

    override suspend fun record(frame: UnknownFrame) = mutex.withLock {
        withContext(io) {
            try {
                db.unknownFrameQueries.transaction {
                    var total = (stored ?: db.unknownFrameQueries.totalBytes().executeAsOne()) + frame.raw.size
                    db.unknownFrameQueries.insert(
                        frame.at.toEpochMilliseconds(), frame.model.name, frame.channel.toLong(), frame.command?.toLong(),
                        frame.firmware, frame.raw,
                    )
                    while (total > capBytes) {
                        val oldest = db.unknownFrameQueries.oldest().executeAsOneOrNull() ?: break
                        db.unknownFrameQueries.delete(oldest.id)
                        total -= oldest.size
                    }
                    afterCommit { stored = total }
                    afterRollback { stored = null }
                }
            } catch (e: Exception) {
                log("unknown-frame log: ${e.message}, frame dropped")
            }
        }
    }

    /** Newest first. */
    fun recent(limit: Long): Flow<List<UnknownFrame>> = db.unknownFrameQueries.recent(limit, ::frame).asFlow().mapToList(io)

    /** Oldest first, for an export the user asked for. */
    suspend fun all(): List<UnknownFrame> = withContext(io) { db.unknownFrameQueries.all(::frame).executeAsList() }

    suspend fun clear() = mutex.withLock {
        withContext(io) { db.unknownFrameQueries.clear() }
        stored = 0
    }

    private fun frame(@Suppress("UNUSED_PARAMETER") id: Long, at: Long, model: String, channel: Long, command: Long?, firmware: String?, raw: ByteArray) =
        UnknownFrame(instant(at), GlassesModel.valueOf(model), channel.toInt(), command?.toInt(), firmware, raw)

    companion object {
        /** 50 MB (decision D23), as the JSON Lines log. */
        const val DEFAULT_CAP_BYTES: Long = 50L * 1000 * 1000
    }
}
