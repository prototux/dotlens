package net.prototux.dotlens.ui.graph

import kotlinx.coroutines.flow.StateFlow
import net.prototux.dotlens.core.data.config.NotesConfig
import net.prototux.dotlens.core.data.config.QuickListConfig

/**
 * The P5 native apps' backends as the screens see them. The defaults answer "not wired" so a graph without them
 * still runs (the desktop simulator tests, a graph built in a test); both apps wire all but Transcribe's history.
 * Settings are not here: they are part of [SettingsStore] (`AppSettings.apps`).
 */
interface NativeApps {
    val secrets: AppSecrets get() = Unwired.Secrets
    val conversate: ConversateBackend get() = Unwired.Conversate
    val teleprompt: TelepromptBackend get() = Unwired.Teleprompt
    val brief: BriefBackend get() = Unwired.Brief
    val transcribe: TranscribeBackend get() = Unwired.Transcribe
    val navigate: NavigateBackend get() = Unwired.Navigate
    val quickList: QuickListBackend get() = Unwired.QuickList
    val notes: NotesBackend get() = Unwired.Notes
    val terminal: TerminalBackend get() = Unwired.Terminal
    val sessions: AppSessions get() = Unwired.Sessions
}

/** A graph without any P5 backend. */
object NoNativeApps : NativeApps

/**
 * The apps' secrets that are not provider fields (those go through [ProviderConfig]): [key] is the SecretStore
 * name the feature reads (`QuickListConfig.CALDAV_PASSWORD`, `NotesConfig.CALDAV_PASSWORD`).
 */
enum class AppSecret(val key: String, val label: String) {
    QuickListPassword(QuickListConfig.CALDAV_PASSWORD, "QuickList CalDAV password"),
    NotesPassword(NotesConfig.CALDAV_PASSWORD, "Notes CalDAV password"),
}

/** Values go to the SecretStore and are never read back into the UI; only their presence is known. */
interface AppSecrets {
    val stored: StateFlow<Set<AppSecret>>

    /** Stores [value], or deletes the secret when it is null or empty. Never logs the value. */
    suspend fun set(secret: AppSecret, value: String?): Outcome
}
