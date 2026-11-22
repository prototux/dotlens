package net.prototux.nothingeven.ui.apps.terminal

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.terminal.EvenTerminalPairing
import net.prototux.nothingeven.ui.common.ActionStatus
import net.prototux.nothingeven.ui.common.ActionTracker
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.Loaded
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.TerminalSession
import net.prototux.nothingeven.ui.model.Feature
import net.prototux.nothingeven.ui.model.ProviderRef
import net.prototux.nothingeven.ui.model.SecretRef
import net.prototux.nothingeven.ui.providers.ProviderKinds
import net.prototux.nothingeven.ui.providers.ProvidersModel

/** The last session listing. */
data class SessionsUi(val sessions: List<TerminalSession> = emptyList(), val result: Outcome? = null)

data class TerminalUi(val enabled: Boolean = true, val sessions: SessionsUi = SessionsUi(), val actions: ActionStatus = ActionStatus())

/**
 * Terminal (D34): the even-terminal server is the `terminal` provider ([providers]: URL, token, agent, test);
 * here the pairing link fills that form in one go, and the server's sessions are listed.
 */
class TerminalModel(private val graph: AppGraph, scope: CoroutineScope) {
    private val actions = ActionTracker(scope)
    private val backend = graph.apps.terminal
    private val sessions = MutableStateFlow(SessionsUi())

    val providers = ProvidersModel(graph, scope, listOf(KIND))

    val state: StateFlow<TerminalUi> = combine(graph.settings.settings, sessions, actions.status) { s, l, a ->
        TerminalUi(s.feature(Feature.Terminal).enabled, l, a)
    }.stateIn(scope, SharingStarted.Eagerly, TerminalUi())

    /**
     * The URL even-terminal prints (`http://host:port?token=…&defaultProvider=…`): the server root and agent go
     * to the provider's settings, the token only to the secret store. The token never appears in a notice.
     */
    fun usePairingLink(text: String) = actions.run(LINK) {
        val pairing = EvenTerminalPairing.parse(text).getOrElse { return@run Outcome.Failed("Not a pairing link: ${it.message}") }
        val fields = buildMap {
            put(URL, SettingValue.Text(pairing.url))
            pairing.defaultProvider?.let { put(AGENT, SettingValue.Text(it)) }
        }
        val saved = graph.settings.update { s ->
            s.copy(providers = s.providers.withValues(REF, s.providers.values(REF) + fields).withSelected(KIND, REF.id))
        }
        if (saved !is Outcome.Ok) return@run saved
        when (val r = graph.providers.setSecret(SecretRef(REF, TOKEN), pairing.token)) {
            is Outcome.Ok -> Outcome.Ok("Server ${pairing.url} and its token saved")
            else -> r
        }
    }

    fun listSessions() = actions.run(SESSIONS) {
        val r = backend.sessions()
        val list = (r as? Loaded.Ok)?.value.orEmpty()
        val outcome = when (r) {
            is Loaded.Ok -> Outcome.Ok(if (list.isEmpty()) "No sessions" else "${list.size} sessions")
            is Loaded.Failed -> r.outcome
        }
        sessions.value = SessionsUi(list, outcome)
        outcome
    }

    fun dismissNotice() = actions.dismiss()

    companion object {
        const val LINK = "Use the pairing link"
        const val SESSIONS = "List sessions"

        /** :core:providers `TerminalServer` kind and `EvenTerminalFactory` field keys. */
        const val KIND = ProviderKinds.TERMINAL
        val REF = ProviderRef(KIND, "even_terminal")
        private const val URL = "url"
        private const val TOKEN = "token"
        private const val AGENT = "default_provider"
    }
}
