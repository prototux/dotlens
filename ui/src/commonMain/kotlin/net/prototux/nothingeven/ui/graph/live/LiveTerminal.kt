package net.prototux.nothingeven.ui.graph.live

import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.terminal.TerminalServer
import net.prototux.nothingeven.ui.graph.Loaded
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.TerminalBackend
import net.prototux.nothingeven.ui.graph.TerminalSession

/** The Terminal screen's session list, from the `terminal` provider's server ([server], D34). */
class LiveTerminal(private val server: suspend () -> TerminalServer?) : TerminalBackend {
    override suspend fun sessions(): Loaded<List<TerminalSession>> {
        val s = server() ?: return Loaded.Failed(Outcome.Failed("Set up the even-terminal server (URL and token) in Providers first"))
        return when (val r = s.sessions()) {
            // The API gives no time per session (`GET /api/sessions`); its order is newest first.
            is ProviderResult.Ok -> Loaded.Ok(r.value.map { TerminalSession(it.id, it.title, null, it.provider, it.state.name.lowercase()) })
            is ProviderResult.Failed -> Loaded.Failed(Outcome.Failed(r.error.message))
        }
    }
}
