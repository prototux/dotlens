package net.prototux.dotlens.ui.graph

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import net.prototux.dotlens.ui.model.CalDavAccount
import net.prototux.dotlens.ui.model.NotesBackendId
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

/**
 * A note the back-end refused (D40): kept on this device until it is sent again. [why] is the back-end's last
 * answer; [theirs] is the back-end's note of the same title with another text (a conflict the user settles).
 */
data class UnsyncedNote(
    val id: String,
    val title: String,
    val text: String,
    val savedAt: Instant?,
    val why: String?,
    val attempts: Int = 0,
    val theirs: String? = null,
)

/** The user's ways out for an unsynced note; nothing is ever merged. */
enum class UnsyncedChoice(val label: String) {
    SendAsNew("Send as a new note"),
    Discard("Discard this copy"),
    KeepOnDevice("Keep on this device only"),
}

/** A note as the editor shows it; [id] is null for a new note. */
data class NoteDraft(val id: String?, val title: String, val text: String, val pinned: Boolean = false)

/** Where the folder picker left the user: [location] is stored, [label] names it in the notice. */
data class FolderPick(val location: String, val label: String)

/** Notes on the back-end in the settings; the glasses' Notes app reads them. */
interface NotesBackend {
    /** The note being dictated with its text on the glasses (G1), as heard so far; null when none is. */
    val dictation: StateFlow<String?> get() = MutableStateFlow(null)
    suspend fun startDictation(): Outcome = Outcome.Unsupported("not in this build")
    suspend fun finishDictation(): Outcome = Outcome.Unsupported("not in this build")

    /** Back-ends this platform can run. */
    val backends: Set<NotesBackendId>

    /** Pinned first, then newest. */
    val notes: StateFlow<List<NoteSummary>>
    val conflicts: StateFlow<List<NoteConflict>>

    /** Why the last read or sync failed, else null. */
    val problem: StateFlow<String?>

    /** Oldest first. The back-end also retries them by itself once it answers again (D40). */
    val unsynced: StateFlow<List<UnsyncedNote>>

    /** One more try on the user's back-end; on success the note leaves [unsynced]. */
    suspend fun sendAgain(id: String): Outcome

    suspend fun choose(id: String, choice: UnsyncedChoice): Outcome

    suspend fun note(id: String): Loaded<NoteDraft>

    /**
     * Creates the note when [NoteDraft.id] is null. A new note the back-end refuses is kept in [unsynced] and
     * counts as saved: [Outcome.Ok] with a notice saying so.
     */
    suspend fun save(note: NoteDraft): Outcome

    suspend fun delete(id: String): Outcome

    /** The platform's folder picker (SAF tree on Android, a directory on desktop); [Loaded.Failed] when cancelled. */
    suspend fun pickFolder(): Loaded<FolderPick>

    suspend fun resolve(conflictId: String, choice: ConflictChoice): Outcome
    suspend fun refresh(): Outcome

    /** One request to [account] with [password], or the stored password when null. */
    suspend fun testAccount(account: CalDavAccount, password: String?): Outcome
}
