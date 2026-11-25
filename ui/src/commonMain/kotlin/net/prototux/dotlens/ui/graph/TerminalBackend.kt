package net.prototux.nothingeven.ui.graph

import kotlin.time.Instant

/**
 * An even-terminal session (`GET /api/sessions`). [readOnly]: listed but not started by the server in this run, or
 * one agentd cannot drive; it can be read, never prompted (a prompt would resume a costly copy). [liveness]: where
 * agentd says it runs, in plain words; null on plain even-terminal.
 */
data class TerminalSession(
    val id: String,
    val title: String,
    val at: Instant?,
    val provider: String,
    val status: String?,
    val readOnly: Boolean = false,
    val liveness: String? = null,
)

/**
 * The even-terminal server the glasses' Terminal app talks to (D34). Its URL, token and agent are the `terminal`
 * provider's fields (Providers forms); this lists what the configured server holds.
 */
interface TerminalBackend {
    /** The configured server's recent sessions, newest first. */
    suspend fun sessions(): Loaded<List<TerminalSession>>
}
