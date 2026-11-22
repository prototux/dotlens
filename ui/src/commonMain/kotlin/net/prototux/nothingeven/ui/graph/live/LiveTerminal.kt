package net.prototux.nothingeven.ui.graph.live

import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.terminal.AgentSession
import net.prototux.nothingeven.core.providers.terminal.Liveness
import net.prototux.nothingeven.core.providers.terminal.TerminalServer
import net.prototux.nothingeven.core.providers.terminal.UpdateCheck
import net.prototux.nothingeven.ui.graph.Loaded
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.TerminalBackend
import net.prototux.nothingeven.ui.graph.TerminalSession

/** The Terminal screen's session list, from the `terminal` provider's server ([server], D34). */
class LiveTerminal(private val server: suspend () -> TerminalServer?) : TerminalBackend {
    override suspend fun sessions(): Loaded<List<TerminalSession>> {
        val s = server() ?: return notSetUp()
        return when (val r = s.sessions()) {
            // The API gives no time per session (`GET /api/sessions`); its order is newest first.
            is ProviderResult.Ok -> Loaded.Ok(
                r.value.map {
                    val status = it.state.name.lowercase().let { state -> if (it.readOnly) "$state, read-only" else state }
                    TerminalSession(it.id, it.title, null, it.provider, status, it.readOnly, livenessText(it))
                },
            )
            is ProviderResult.Failed -> Loaded.Failed(Outcome.Failed(r.error.message))
        }
    }

    /** Whether the server has a newer even-terminal release (`/api/update-check`); for the Terminal screen. */
    suspend fun updateCheck(): Loaded<UpdateCheck> {
        val s = server() ?: return notSetUp()
        return when (val r = s.updateCheck()) {
            is ProviderResult.Ok -> Loaded.Ok(r.value)
            is ProviderResult.Failed -> Loaded.Failed(Outcome.Failed(r.error.message))
        }
    }

    private fun notSetUp() = Loaded.Failed(Outcome.Failed("Set up the even-terminal server (URL and token) in Providers first"))
}

/** agentd's liveness, drive and canApprove in plain words; null when the server reports none (plain even-terminal). */
internal fun livenessText(s: AgentSession): String? {
    val where = when (s.liveness ?: return null) {
        Liveness.Terminal -> if (s.readOnly) "open in a terminal that cannot take prompts from here" else "open in a terminal, prompts via ${s.drive}"
        Liveness.Hosted -> "run by the server"
        Liveness.Ended -> "ended, a prompt resumes it"
        Liveness.Unknown -> "not known whether it runs"
    }
    return if (s.canApprove == false) "$where; its requests cannot be answered from here" else where
}
