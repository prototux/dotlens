package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapLatest
import net.prototux.nothingeven.core.data.db.AssistantHistory
import net.prototux.nothingeven.core.features.evenai.history.DbHistoryStore
import net.prototux.nothingeven.ui.graph.AiHistory
import net.prototux.nothingeven.ui.graph.AiSessionSummary
import net.prototux.nothingeven.ui.graph.AiTurnEntry
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.model.AssistantBackendId

/** The Even AI screen's history on the database: the same rows the glasses' history pages read. */
@OptIn(ExperimentalCoroutinesApi::class)
class DbAiHistory(private val db: AssistantHistory) : AiHistory {
    private val turns = DbHistoryStore(db)

    override fun sessions(query: String, limit: Int): Flow<List<AiSessionSummary>> {
        val rows = if (query.isBlank()) db.sessions(limit.toLong()) else db.search(query.trim(), limit.toLong())
        // Re-read per session for its turn count and title; sessions without a saved turn are left out.
        return rows.mapLatest { list ->
            list.mapNotNull { row ->
                turns.session(row.id)?.let { s ->
                    AiSessionSummary(s.id, s.startedAt, s.title, s.turns, AssistantBackendId.entries.firstOrNull { it.configName() == row.backend })
                }
            }
        }
    }

    override suspend fun turns(session: Long): List<AiTurnEntry> =
        turns.turns(session).map { AiTurnEntry(it.at, it.question, it.answer.ifEmpty { it.failed?.name.orEmpty() }) }

    override suspend fun delete(session: Long): Outcome = try {
        turns.deleteSession(session)
        Outcome.Ok()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Outcome.Failed("Not deleted: ${e.message ?: e::class.simpleName}")
    }
}
