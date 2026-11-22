package net.prototux.nothingeven.core.features.teleprompt

import net.prototux.nothingeven.core.data.db.teleprompt.ScriptRepository
import kotlin.time.Instant

/** A script as the teleprompter needs it. */
data class PromptScript(val id: Long, val title: String, val text: String)

/** Where the teleprompter's scripts live; [DbScriptLibrary] in the apps, a fake in tests. */
interface ScriptLibrary {
    /** Most recently used or edited first. */
    suspend fun recent(limit: Int): List<PromptScript>

    suspend fun script(id: Long): PromptScript?

    suspend fun used(id: Long, at: Instant)
}

/** The scripts in the app database (table `script`). */
class DbScriptLibrary(private val repo: ScriptRepository) : ScriptLibrary {
    override suspend fun recent(limit: Int): List<PromptScript> =
        repo.recentOnce(limit.toLong()).map { PromptScript(it.id, it.title, it.body) }

    override suspend fun script(id: Long): PromptScript? = repo.byId(id)?.let { PromptScript(it.id, it.title, it.body) }

    override suspend fun used(id: Long, at: Instant) = repo.used(id, at)
}
