package net.prototux.dotlens.ui.graph

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import net.prototux.dotlens.core.features.brief.BriefAsk
import net.prototux.dotlens.core.features.brief.BriefState
import net.prototux.dotlens.ui.model.CalDavAccount
import net.prototux.dotlens.ui.model.DecisionBackendId
import net.prototux.dotlens.ui.model.NavSource
import net.prototux.dotlens.ui.model.NotesBackendId
import net.prototux.dotlens.ui.model.QuickListBackendId
import net.prototux.dotlens.ui.model.TaskProviderApp

/** The [NativeApps] and firmware defaults: empty data, every action [Outcome.Unsupported]. */
internal object Unwired {
    const val WHY = "not available in this version yet"
    private val no = Outcome.Unsupported(WHY)

    private fun <T> none(value: T): StateFlow<T> = MutableStateFlow(value).asStateFlow()

    object Secrets : AppSecrets {
        override val stored = none(emptySet<AppSecret>())
        override suspend fun set(secret: AppSecret, value: String?) = no
    }

    object Conversate : ConversateBackend {
        override val readiness = none(mapOf(DecisionBackendId.Rules to Readiness(false, "Conversate is $WHY")))
        override val prepNotes = none(emptyList<PrepNote>())
        override suspend fun savePrepNote(note: PrepNote) = no
        override suspend fun deletePrepNote(id: String) = no
        override val knowledge = none(emptyList<KnowledgeFile>())
        override suspend fun addKnowledgeFiles() = no
        override suspend fun removeKnowledgeFile(id: String) = no
        override fun sessions(query: String, limit: Int): Flow<List<ConversateSessionSummary>> = flowOf(emptyList())
        override suspend fun session(id: Long): ConversateSession? = null
        override suspend fun deleteSession(id: Long) = no
        override suspend fun actionItemsToQuickList(id: Long) = no
        override fun evaluate(backend: DecisionBackendId): Flow<EvalEvent> = flowOf(EvalEvent.Done(no, null))
    }

    object Teleprompt : TelepromptBackend {
        override val scripts = none(emptyList<Script>())
        override val showing = none<String?>(null)
        override suspend fun save(script: Script) = no
        override suspend fun delete(id: String) = no
        override suspend fun import() = no
        override suspend fun start(id: String) = no
        override suspend fun stop() = no
    }

    object Brief : BriefBackend {
        override val state = none(BriefState())
        override suspend fun ask(what: BriefAsk): Outcome = no
    }

    object Transcribe : TranscribeBackend {
        override val keepsHistory = false
        override fun transcripts(query: String, limit: Int): Flow<List<TranscriptSummary>> = flowOf(emptyList())
        override suspend fun transcript(id: Long): Transcript? = null
        override suspend fun delete(id: Long) = no
        override suspend fun exportToNotes(id: Long) = no
    }

    object Navigate : NavigateBackend {
        override suspend fun search(query: String): Loaded<List<Place>> = Loaded.Failed(no)
        override val favorites = none(emptyList<Place>())
        override val recent = none(emptyList<Place>())
        override suspend fun setFavorite(place: Place, favorite: Boolean) = no
        override suspend fun clearRecent() = no
        override suspend fun start(place: Place) = no
        override suspend fun stop() = no
        override val guidance = none<Guidance?>(null)
        override val sources = none(emptyMap<NavSource, SourceStatus>())
        override suspend fun openSetup(source: NavSource) = no
    }

    object QuickList : QuickListBackend {
        override val backends = setOf(QuickListBackendId.Local)
        override val items = none(emptyList<TaskItem>())
        override val problem = none<String?>(null)
        override suspend fun add(title: String) = no
        override suspend fun setDone(id: String, done: Boolean) = no
        override suspend fun delete(id: String) = no
        override suspend fun refresh() = no
        override suspend fun testAccount(account: CalDavAccount, password: String?) = no
        override val taskApps = none(emptyList<TaskAppStatus>())
        override suspend fun requestAccess(app: TaskProviderApp) = no
    }

    object Notes : NotesBackend {
        override val backends = setOf(NotesBackendId.Local)
        override val notes = none(emptyList<NoteSummary>())
        override val conflicts = none(emptyList<NoteConflict>())
        override val problem = none<String?>(null)
        override val unsynced = none(emptyList<UnsyncedNote>())
        override suspend fun sendAgain(id: String) = no
        override suspend fun choose(id: String, choice: UnsyncedChoice) = no
        override suspend fun note(id: String): Loaded<NoteDraft> = Loaded.Failed(no)
        override suspend fun save(note: NoteDraft) = no
        override suspend fun delete(id: String) = no
        override suspend fun pickFolder(): Loaded<FolderPick> = Loaded.Failed(no)
        override suspend fun resolve(conflictId: String, choice: ConflictChoice) = no
        override suspend fun refresh() = no
        override suspend fun testAccount(account: CalDavAccount, password: String?) = no
    }

    object Terminal : TerminalBackend {
        override suspend fun sessions(): Loaded<List<TerminalSession>> = Loaded.Failed(no)
    }

    object Firmware : FirmwareBackend {
        override val packages = none(emptyList<FirmwarePackage>())
        override suspend fun importPackage(target: FirmwareTarget): Loaded<FirmwarePackage> = Loaded.Failed(no)
        override suspend fun forget(id: String) = no
        override suspend fun checkEven(target: FirmwareTarget, approval: EvenServersApproval): Loaded<List<EvenRelease>> = Loaded.Failed(no)
        override fun download(release: EvenRelease, approval: EvenServersApproval): Flow<DownloadEvent> = flowOf(DownloadEvent.Failed(no))
        override fun checks(pkg: FirmwarePackage): Flow<List<SafetyCheck>> = flowOf(emptyList())
        override fun rehearse(pkg: FirmwarePackage): Flow<FlashEvent> = flowOf(FlashEvent.Failed(FlashStep.Preparing, "Firmware updates are $WHY"))
        override fun flash(pkg: FirmwarePackage, consent: RealFlashConsent): Flow<FlashEvent> =
            flowOf(FlashEvent.Failed(FlashStep.Preparing, "Updating real hardware is turned off in this version"))
    }

    object Sessions : AppSessions {
        override val running = none(emptySet<SessionApp>())
        override suspend fun start(app: SessionApp) = no
        override suspend fun stop(app: SessionApp) = no
    }
}
