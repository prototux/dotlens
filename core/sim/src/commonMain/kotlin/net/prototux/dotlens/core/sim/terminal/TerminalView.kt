package net.prototux.nothingeven.core.sim.terminal

/** One content item as the glasses draw it; [kind] is the wire's `TerminalContentKind` value. */
data class SimContent(val id: Int, val kind: Int, val text: String)

data class SimSession(val id: Int, val title: String, val agent: Int, val state: Int)

/** The query overlay; [options] are (wire option id, text). */
data class SimQuery(val session: Int, val id: Int, val question: String, val options: List<Pair<Int, String>>)

/**
 * The simulated Terminal app (SID 48) as the firmware would draw it, inferred from `terminal.proto` 2.4.1: the
 * session list, each session's content in upsert order, its state and thinking word, the query overlay and the
 * voice transcript. Enum fields hold wire values (see `terminal.proto`). [problems] lists phone mistakes.
 */
data class TerminalView(
    val open: Boolean = false,
    val agents: List<Pair<Int, String>> = emptyList(),
    val sessions: List<SimSession> = emptyList(),
    val current: Int = 0,
    val content: Map<Int, List<SimContent>> = emptyMap(),
    val states: Map<Int, Int> = emptyMap(),
    val thinkingWord: String? = null,
    val query: SimQuery? = null,
    val asr: String = "",
    val asrFinal: Boolean = false,
    /** A new session waits for its first prompt; the agent id. */
    val newSessionAgent: Int? = null,
    /** Sessions with a BEGIN not yet closed by an END. */
    val syncing: Set<Int> = emptySet(),
    val errors: List<Int> = emptyList(),
    /** The phone's TerminalClose error code, once it closed the app. */
    val closedWith: Int? = null,
    val heartbeats: Int = 0,
    val problems: List<String> = emptyList(),
) {
    /** The texts of [session]'s content, in order. */
    fun texts(session: Int = current): List<String> = content[session].orEmpty().map { it.text }
}
