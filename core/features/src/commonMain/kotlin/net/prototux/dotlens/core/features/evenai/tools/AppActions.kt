package net.prototux.nothingeven.core.features.evenai.tools

import net.prototux.nothingeven.core.device.PortResult

data class TaskItem(val id: Long, val text: String, val done: Boolean)

interface TaskList {
    suspend fun tasks(): List<TaskItem>
    suspend fun add(text: String): PortResult
    suspend fun setDone(id: Long, done: Boolean): PortResult
}

interface Navigator {
    suspend fun start(destination: String, origin: String?): PortResult
    suspend fun stop(): PortResult
}

interface Teleprompter {
    /** [name] null: the first script. */
    suspend fun show(name: String?): PortResult
    suspend fun page(number: Int): PortResult
    suspend fun stop(): PortResult
}

interface Conversation {
    suspend fun start(note: String?): PortResult
    suspend fun stop(): PortResult

    /** What was said in the running session, empty when none runs. */
    suspend fun transcript(): String
}

interface Translator {
    suspend fun start(source: String?, target: String?): PortResult
    suspend fun stop(): PortResult
}

interface NoteList {
    /** Titles of the newest notes, newest first. */
    suspend fun recent(max: Int): List<String>
}

/**
 * What the other glasses apps offer the assistant (the `g2_` tools and voice intents that are not settings).
 * The app graph wires in the features that exist; a null member takes its tools away (P5 features).
 */
data class AppActions(
    val tasks: TaskList? = null,
    val navigator: Navigator? = null,
    val teleprompter: Teleprompter? = null,
    val conversation: Conversation? = null,
    val translator: Translator? = null,
    val notes: NoteList? = null,
    /** Re-push the dashboard widgets; true clears the stale ones first. */
    val refreshDashboard: (suspend (clear: Boolean) -> PortResult)? = null,
)
