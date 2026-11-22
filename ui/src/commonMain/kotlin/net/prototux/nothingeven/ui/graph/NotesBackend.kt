package net.prototux.nothingeven.ui.graph

import kotlinx.coroutines.flow.StateFlow
import net.prototux.nothingeven.ui.model.CalDavAccount
import net.prototux.nothingeven.ui.model.NotesBackendId
import kotlin.time.Instant

data class NoteSummary(val id: String, val title: String, val pinned: Boolean, val updatedAt: Instant?)

/** A note changed here and on the back-end since the last sync; neither copy has been dropped. */
data class NoteConflict(
    val id: String,
    val title: String,
    val mine: String,
    val theirs: String,
    val mineAt: Instant?,
    val theirsAt: Instant?,
)

enum class ConflictChoice(val label: String) { KeepMine("Keep mine"), KeepTheirs("Keep theirs"), KeepBoth("Keep both") }

/** Where the folder picker left the user: [location] is stored, [label] names it in the notice. */
data class FolderPick(val location: String, val label: String)

/** Notes on the back-end in the settings; the glasses' Notes app reads them. */
interface NotesBackend {
    /** Back-ends this platform can run. */
    val backends: Set<NotesBackendId>

    /** Pinned first, then newest. */
    val notes: StateFlow<List<NoteSummary>>
    val conflicts: StateFlow<List<NoteConflict>>

    /** Why the last read or sync failed, else null. */
    val problem: StateFlow<String?>

    /** The platform's folder picker (SAF tree on Android, a directory on desktop); [Loaded.Failed] when cancelled. */
    suspend fun pickFolder(): Loaded<FolderPick>

    suspend fun resolve(conflictId: String, choice: ConflictChoice): Outcome
    suspend fun refresh(): Outcome

    /** One request to [account] with [password], or the stored password when null. */
    suspend fun testAccount(account: CalDavAccount, password: String?): Outcome
}
