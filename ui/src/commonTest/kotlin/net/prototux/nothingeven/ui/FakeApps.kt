package net.prototux.nothingeven.ui

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import net.prototux.nothingeven.ui.graph.AppSecret
import net.prototux.nothingeven.ui.graph.AppSecrets
import net.prototux.nothingeven.ui.graph.AppSessions
import net.prototux.nothingeven.ui.graph.ConflictChoice
import net.prototux.nothingeven.ui.graph.ConversateBackend
import net.prototux.nothingeven.ui.graph.ConversateSession
import net.prototux.nothingeven.ui.graph.ConversateSessionSummary
import net.prototux.nothingeven.ui.graph.EvalEvent
import net.prototux.nothingeven.ui.graph.EvalReport
import net.prototux.nothingeven.ui.graph.FolderPick
import net.prototux.nothingeven.ui.graph.Guidance
import net.prototux.nothingeven.ui.graph.KnowledgeFile
import net.prototux.nothingeven.ui.graph.Loaded
import net.prototux.nothingeven.ui.graph.NativeApps
import net.prototux.nothingeven.ui.graph.NavigateBackend
import net.prototux.nothingeven.ui.graph.NoteConflict
import net.prototux.nothingeven.ui.graph.NoteDraft
import net.prototux.nothingeven.ui.graph.NoteSummary
import net.prototux.nothingeven.ui.graph.NotesBackend
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.Place
import net.prototux.nothingeven.ui.graph.PrepNote
import net.prototux.nothingeven.ui.graph.QuickListBackend
import net.prototux.nothingeven.ui.graph.Readiness
import net.prototux.nothingeven.ui.graph.Script
import net.prototux.nothingeven.ui.graph.SessionApp
import net.prototux.nothingeven.ui.graph.SourceStatus
import net.prototux.nothingeven.ui.graph.TaskAppStatus
import net.prototux.nothingeven.ui.graph.TaskItem
import net.prototux.nothingeven.ui.graph.TelepromptBackend
import net.prototux.nothingeven.ui.graph.TerminalBackend
import net.prototux.nothingeven.ui.graph.TerminalSession
import net.prototux.nothingeven.ui.graph.TranscribeBackend
import net.prototux.nothingeven.ui.graph.Transcript
import net.prototux.nothingeven.ui.graph.TranscriptSummary
import net.prototux.nothingeven.ui.graph.UnsyncedChoice
import net.prototux.nothingeven.ui.graph.UnsyncedNote
import net.prototux.nothingeven.ui.model.CalDavAccount
import net.prototux.nothingeven.ui.model.DecisionBackendId
import net.prototux.nothingeven.ui.model.NavSource
import net.prototux.nothingeven.ui.model.NotesBackendId
import net.prototux.nothingeven.ui.model.QuickListBackendId
import net.prototux.nothingeven.ui.model.TaskProviderApp

/** Every P5 backend as a recording fake. */
class FakeApps : NativeApps {
    override val secrets = FakeAppSecrets()
    override val conversate = FakeConversate()
    override val teleprompt = FakeTeleprompt()
    override val transcribe = FakeTranscribe()
    override val navigate = FakeNavigate()
    override val quickList = FakeQuickList()
    override val notes = FakeNotes()
    override val terminal = FakeTerminal()
    override val sessions = FakeSessions()
}

class FakeSessions : AppSessions {
    override val running = MutableStateFlow<Set<SessionApp>>(emptySet())
    val calls = mutableListOf<String>()
    var answer: Outcome = Outcome.Ok()

    override suspend fun start(app: SessionApp): Outcome = answer.also { calls += "start $app"; if (it is Outcome.Ok) running.value += app }
    override suspend fun stop(app: SessionApp): Outcome = answer.also { calls += "stop $app"; if (it is Outcome.Ok) running.value -= app }
}

class FakeAppSecrets : AppSecrets {
    override val stored = MutableStateFlow<Set<AppSecret>>(emptySet())
    val writes = mutableListOf<Pair<AppSecret, String?>>()

    override suspend fun set(secret: AppSecret, value: String?): Outcome {
        writes += secret to value
        stored.value = if (value.isNullOrEmpty()) stored.value - secret else stored.value + secret
        return Outcome.Ok()
    }
}

class FakeConversate : ConversateBackend {
    override val readiness = MutableStateFlow(mapOf(DecisionBackendId.Rules to Readiness(true, "always")))
    override val prepNotes = MutableStateFlow<List<PrepNote>>(emptyList())
    override val knowledge = MutableStateFlow<List<KnowledgeFile>>(emptyList())
    val sessions = MutableStateFlow<List<ConversateSession>>(emptyList())
    val calls = mutableListOf<String>()

    /** What [evaluate] emits; the default scores 4 windows. */
    var evalEvents: (DecisionBackendId) -> Flow<EvalEvent> = { id ->
        flowOf(EvalEvent.Progress(2, 4), EvalEvent.Progress(4, 4), EvalEvent.Done(Outcome.Ok("scored"), EvalReport(id, 4, 2, 2, 1, 40)))
    }

    override suspend fun savePrepNote(note: PrepNote): Outcome {
        calls += "save ${note.title}"
        prepNotes.value = listOf(note.copy(id = note.id ?: "n${prepNotes.value.size}")) + prepNotes.value.filter { it.id != note.id }
        return Outcome.Ok()
    }

    override suspend fun deletePrepNote(id: String): Outcome = Outcome.Ok().also { calls += "delete $id"; prepNotes.value = prepNotes.value.filter { it.id != id } }
    override suspend fun addKnowledgeFiles(): Outcome = Outcome.Ok("2 files").also { calls += "addFiles" }
    override suspend fun removeKnowledgeFile(id: String): Outcome = Outcome.Ok().also { calls += "removeFile $id" }

    override fun sessions(query: String, limit: Int): Flow<List<ConversateSessionSummary>> =
        sessions.map { all -> all.map { it.summary }.filter { query.isBlank() || query in it.title } }

    override suspend fun session(id: Long): ConversateSession? = sessions.value.firstOrNull { it.summary.id == id }

    override suspend fun deleteSession(id: Long): Outcome = Outcome.Ok().also { sessions.value = sessions.value.filter { it.summary.id != id } }

    override suspend fun actionItemsToQuickList(id: Long): Outcome = Outcome.Ok("3 items").also { calls += "toQuickList $id" }

    override fun evaluate(backend: DecisionBackendId): Flow<EvalEvent> = evalEvents(backend).also { calls += "eval $backend" }
}

class FakeTeleprompt : TelepromptBackend {
    override val scripts = MutableStateFlow<List<Script>>(emptyList())
    override val showing = MutableStateFlow<String?>(null)
    val calls = mutableListOf<String>()

    override suspend fun save(script: Script): Outcome {
        calls += "save ${script.title}"
        scripts.value = listOf(script.copy(id = script.id ?: "s${scripts.value.size}")) + scripts.value.filter { it.id != script.id }
        return Outcome.Ok()
    }

    override suspend fun delete(id: String): Outcome = Outcome.Ok().also { scripts.value = scripts.value.filter { it.id != id } }
    override suspend fun import(): Outcome = Outcome.Ok("1 script").also { calls += "import" }
    override suspend fun start(id: String): Outcome = Outcome.Ok().also { calls += "start $id"; showing.value = id }
    override suspend fun stop(): Outcome = Outcome.Ok().also { calls += "stop"; showing.value = null }
}

class FakeTranscribe : TranscribeBackend {
    val saved = MutableStateFlow<List<Transcript>>(emptyList())
    val calls = mutableListOf<String>()

    override fun transcripts(query: String, limit: Int): Flow<List<TranscriptSummary>> =
        saved.map { all -> all.map { it.summary }.filter { query.isBlank() || query in it.title } }.also { calls += "list '$query'" }

    override suspend fun transcript(id: Long): Transcript? = saved.value.firstOrNull { it.summary.id == id }
    override suspend fun delete(id: Long): Outcome = Outcome.Ok().also { saved.value = saved.value.filter { it.summary.id != id } }
    override suspend fun exportToNotes(id: Long): Outcome = Outcome.Ok("Note 'Standup'").also { calls += "export $id" }
}

class FakeNavigate : NavigateBackend {
    var found: Loaded<List<Place>> = Loaded.Ok(emptyList())
    override val favorites = MutableStateFlow<List<Place>>(emptyList())
    override val recent = MutableStateFlow<List<Place>>(emptyList())
    override val guidance = MutableStateFlow<Guidance?>(null)
    override val sources = MutableStateFlow<Map<NavSource, SourceStatus>>(emptyMap())
    val calls = mutableListOf<String>()

    override suspend fun search(query: String): Loaded<List<Place>> = found.also { calls += "search $query" }

    override suspend fun setFavorite(place: Place, favorite: Boolean): Outcome {
        favorites.value = if (favorite) favorites.value + place else favorites.value - place
        return Outcome.Ok()
    }

    override suspend fun clearRecent(): Outcome = Outcome.Ok().also { recent.value = emptyList() }
    override suspend fun start(place: Place): Outcome = Outcome.Ok().also { calls += "start ${place.name}" }
    override suspend fun stop(): Outcome = Outcome.Ok().also { calls += "stop" }
    override suspend fun openSetup(source: NavSource): Outcome = Outcome.Ok().also { calls += "setup $source" }
}

class FakeQuickList : QuickListBackend {
    override var backends = setOf(QuickListBackendId.Local, QuickListBackendId.CalDav)
    override val items = MutableStateFlow<List<TaskItem>>(emptyList())
    override val problem = MutableStateFlow<String?>(null)
    override val taskApps = MutableStateFlow<List<TaskAppStatus>>(emptyList())
    val calls = mutableListOf<String>()
    var testAnswer: Outcome = Outcome.Ok("12 tasks")

    override suspend fun add(title: String): Outcome = Outcome.Ok().also { calls += "add $title" }
    override suspend fun setDone(id: String, done: Boolean): Outcome = Outcome.Ok().also { calls += "done $id $done" }
    override suspend fun delete(id: String): Outcome = Outcome.Ok().also { calls += "delete $id" }
    override suspend fun refresh(): Outcome = Outcome.Ok().also { calls += "refresh" }
    override suspend fun testAccount(account: CalDavAccount, password: String?): Outcome = testAnswer.also { calls += "test ${account.url} $password" }
    override suspend fun requestAccess(app: TaskProviderApp): Outcome = Outcome.Ok().also { calls += "access $app" }
}

class FakeNotes : NotesBackend {
    override var backends = setOf(NotesBackendId.Local, NotesBackendId.MarkdownFolder)
    override val notes = MutableStateFlow<List<NoteSummary>>(emptyList())
    override val conflicts = MutableStateFlow<List<NoteConflict>>(emptyList())
    override val problem = MutableStateFlow<String?>(null)
    override val unsynced = MutableStateFlow<List<UnsyncedNote>>(emptyList())
    val stored = mutableMapOf<String, NoteDraft>()

    /** What sendAgain answers per id; an Ok also takes the note off [unsynced]. */
    val sendAnswers = mutableMapOf<String, Outcome>()
    var pick: Loaded<FolderPick> = Loaded.Ok(FolderPick("content://com.android.externalstorage.documents/tree/primary%3ANotes", "Notes"))
    val calls = mutableListOf<String>()

    override suspend fun pickFolder(): Loaded<FolderPick> = pick.also { calls += "pick" }
    override suspend fun resolve(conflictId: String, choice: ConflictChoice): Outcome = Outcome.Ok().also { calls += "resolve $conflictId $choice" }
    override suspend fun refresh(): Outcome = Outcome.Ok().also { calls += "refresh" }
    override suspend fun testAccount(account: CalDavAccount, password: String?): Outcome = Outcome.Ok().also { calls += "test ${account.url}" }

    override suspend fun sendAgain(id: String): Outcome = (sendAnswers[id] ?: Outcome.Ok()).also {
        calls += "send $id"
        if (it is Outcome.Ok) unsynced.value = unsynced.value.filter { n -> n.id != id }
    }

    override suspend fun choose(id: String, choice: UnsyncedChoice): Outcome = Outcome.Ok().also {
        calls += "choose $id $choice"
        unsynced.value = unsynced.value.filter { n -> n.id != id }
    }

    override suspend fun note(id: String): Loaded<NoteDraft> =
        stored[id]?.let { Loaded.Ok(it) } ?: Loaded.Failed(Outcome.Failed("no note $id"))

    override suspend fun save(note: NoteDraft): Outcome {
        val id = note.id ?: "n${stored.size + 1}"
        calls += "save $id ${note.title}"
        stored[id] = note.copy(id = id)
        return Outcome.Ok()
    }

    override suspend fun delete(id: String): Outcome = Outcome.Ok().also { calls += "delete $id"; stored -= id }
}

class FakeTerminal : TerminalBackend {
    var answer: Loaded<List<TerminalSession>> = Loaded.Ok(emptyList())
    override suspend fun sessions(): Loaded<List<TerminalSession>> = answer
}
