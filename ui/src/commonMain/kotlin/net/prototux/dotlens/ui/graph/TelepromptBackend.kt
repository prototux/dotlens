package net.prototux.nothingeven.ui.graph

import kotlinx.coroutines.flow.StateFlow
import kotlin.time.Instant

data class Script(val id: String?, val title: String, val text: String, val updatedAt: Instant? = null)

/** Teleprompt's scripts and the glasses' session. Mode and speed come from the settings. */
interface TelepromptBackend {
    /** Newest first. */
    val scripts: StateFlow<List<Script>>

    /** Null while nothing is shown; else the script on the glasses. */
    val showing: StateFlow<String?>

    /** A script without [Script.id] is added. */
    suspend fun save(script: Script): Outcome
    suspend fun delete(id: String): Outcome

    /** Opens the platform's file picker; each text or Markdown file picked becomes a script. */
    suspend fun import(): Outcome

    /** Shows the script on the glasses with the saved mode and speed. */
    suspend fun start(id: String): Outcome
    suspend fun stop(): Outcome
}
