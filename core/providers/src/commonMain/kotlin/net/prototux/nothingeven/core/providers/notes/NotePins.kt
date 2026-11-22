package net.prototux.nothingeven.core.providers.notes

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.prototux.nothingeven.core.data.notes.NotePinRepository

/** Pins the app keeps for one back-end's notes when the note's own format has no place for one (by [Note.id]). */
interface NotePins {
    suspend fun pinned(): Set<String>

    suspend fun set(id: String, pinned: Boolean)
}

/** For tests and for a back-end without a database: the pins last as long as the process. */
class MemoryNotePins : NotePins {
    private val lock = Mutex()
    private val ids = mutableSetOf<String>()

    override suspend fun pinned(): Set<String> = lock.withLock { ids.toSet() }

    override suspend fun set(id: String, pinned: Boolean) {
        lock.withLock { if (pinned) ids += id else ids -= id }
    }
}

/** Pins in the database (`note_pin`), for the back-end [scope] names (the `[notes] folder` value). */
class DbNotePins(private val repo: NotePinRepository, private val scope: String) : NotePins {
    override suspend fun pinned(): Set<String> = repo.pinned(scope)

    override suspend fun set(id: String, pinned: Boolean) = repo.set(scope, id, pinned)
}
