package net.prototux.nothingeven.core.features.terminal

import net.prototux.nothingeven.core.device.terminal.TerminalContentKind
import net.prototux.nothingeven.core.device.terminal.TerminalError
import net.prototux.nothingeven.core.device.terminal.TerminalSessionState
import net.prototux.nothingeven.core.device.terminal.TerminalUpdate
import net.prototux.nothingeven.core.providers.terminal.AgentQuestion
import net.prototux.nothingeven.core.providers.terminal.AgentState
import net.prototux.nothingeven.core.providers.terminal.PermissionOption
import net.prototux.nothingeven.core.providers.terminal.Phase
import net.prototux.nothingeven.core.providers.terminal.TerminalEvent

/**
 * What the wearer's pick on a query overlay means for the server. [Permission.toolUseId] and [Questions.toolUseId]
 * are the request's when the event carried one (agentd then answers only that request), else null.
 */
internal sealed interface QueryAnswer {
    data class Permission(val decision: String, val toolUseId: String? = null) : QueryAnswer

    /** Every question of one `user_question` answered: question text -> chosen label. */
    data class Questions(val answers: Map<String, String>, val toolUseId: String? = null) : QueryAnswer

    /** More questions of the same `user_question` to show first. */
    data class Next(val updates: List<TerminalUpdate>) : QueryAnswer
}

/** Query ids, unique across sessions while the feature runs. */
internal class QueryIds {
    private var last = 0

    fun next(): Int = ++last
}

/**
 * even-terminal events of one session -> Terminal app updates (`docs/specs/even-terminal-api.md` §6). **Every
 * mapping here is inferred** from the two schemas; none is verified against the official app or the glasses:
 * - `status` busy/think_start -> THINKING (+ a thinking word), text_start -> RESPONDING, idle -> IDLE;
 * - `user_prompt` -> USER_INPUT content; `text_delta` -> AGENT_RESULT content streamed into one item between a
 *   content sync BEGIN and END, split into further items at [MAX_CONTENT_BYTES];
 * - `tool_start`/`tool_end` -> TOOL state + one TOOL_ACTIVITY item per tool call (`task_progress` and
 *   `notification` become TOOL_ACTIVITY too: there is no dedicated message, "weak" in §6);
 * - `permission_request`/`user_question` -> AWAIT_USER, a QUERY item and a query overlay; the results -> ANSWER
 *   (agentd's `expired` decision and an empty `question_answer`: the request expired unanswered);
 * - `result` -> its text when nothing streamed (or the failure reason), then IDLE; `error` -> an error message.
 */
internal class TerminalMapper(private val session: Int, private val queryIds: QueryIds) {
    private var lastContent = 0
    private var text: TextRun? = null
    private var streamed = false
    private val tools = mutableMapOf<String, Int>()
    private var progress: Int? = null
    private var thinking = 0
    private val pending = mutableMapOf<Int, Pending>()

    private class TextRun(var content: Int, var text: String)

    private sealed interface Pending {
        class Permission(val options: List<PermissionOption>, val toolUseId: String?) : Pending

        class Questions(val questions: List<AgentQuestion>, val index: Int, val answers: Map<String, String>, val toolUseId: String?) : Pending
    }

    fun map(e: TerminalEvent): List<TerminalUpdate> = when (e) {
        is TerminalEvent.Status -> status(e.phase)
        is TerminalEvent.UserPrompt -> {
            streamed = false
            endText() + item(TerminalContentKind.UserInput, e.text)
        }
        is TerminalEvent.TextDelta -> appendText(e.text)
        is TerminalEvent.ToolStart -> endText() + state(TerminalSessionState.Tool) +
            upsert(tools.getOrPut(e.toolId) { nextContent() }, TerminalContentKind.ToolActivity, "${e.name}…")
        is TerminalEvent.ToolEnd -> listOf(
            upsert(tools.remove(e.toolId) ?: nextContent(), TerminalContentKind.ToolActivity, e.summary.ifBlank { e.name }),
        )
        is TerminalEvent.TaskProgress -> listOf(
            upsert(progress ?: nextContent().also { progress = it }, TerminalContentKind.ToolActivity, progressText(e)),
        )
        is TerminalEvent.Notification -> item(TerminalContentKind.ToolActivity, listOf(e.title, e.message).filter { it.isNotBlank() }.joinToString(": "))
        is TerminalEvent.PermissionRequest -> permission(e)
        is TerminalEvent.UserQuestion -> questions(e)
        is TerminalEvent.PermissionResult -> {
            pending.values.removeAll { it is Pending.Permission }
            item(TerminalContentKind.Answer, "${e.toolName}: ${decisionText(e.decision)}")
        }
        is TerminalEvent.QuestionAnswer -> {
            pending.values.removeAll { it is Pending.Questions }
            // agentd sends one without answers when the question ended unanswered.
            item(TerminalContentKind.Answer, if (e.answers.isEmpty()) QUESTION_EXPIRED else e.answers.values.joinToString(", "))
        }
        is TerminalEvent.Result -> result(e)
        is TerminalEvent.Error -> endText() + TerminalUpdate.Error(TerminalError.Fail) + item(TerminalContentKind.AgentResult, "Error: ${e.message}")
        is TerminalEvent.Other -> emptyList()
    }

    /**
     * The wearer picked [option] (from 0) on query [query]; null when the query is not this session's, is gone or
     * has no such option. A [QueryAnswer.Permission] or [QueryAnswer.Questions] keeps the query pending until
     * [accepted]: when the server refuses the answer the wearer can pick again. [QueryAnswer.Next] moves on at once
     * (nothing goes to the server until the last question).
     */
    fun reply(query: Int, option: Int): QueryAnswer? = when (val p = pending[query]) {
        null -> null
        is Pending.Permission -> p.options.getOrNull(option)?.let { QueryAnswer.Permission(it.key, p.toolUseId) }
        is Pending.Questions -> {
            val q = p.questions[p.index]
            val label = q.options.getOrNull(option)
            if (label == null) {
                null
            } else {
                // Keyed by the question text: the api doc does not name the key; inferred from AskUserQuestion.
                val answers = p.answers + (q.question to label)
                if (p.index + 1 < p.questions.size) {
                    pending.remove(query)
                    QueryAnswer.Next(ask(p.questions, p.index + 1, answers, p.toolUseId))
                } else {
                    QueryAnswer.Questions(answers, p.toolUseId)
                }
            }
        }
    }

    /** The server took the answer to [query]: it is no longer pending. */
    fun accepted(query: Int) {
        pending.remove(query)
    }

    /**
     * The server says [query]'s request is no longer pending (agentd's `request_not_pending`: expired, or answered
     * in the terminal): it is dropped, and the session leaves AWAIT_USER (which closes the overlay, inferred as for
     * the `permission_result` mapping) unless another query still waits. [live] is the session's state from a
     * fresh `/status`, null when it could not be read; "awaiting" without a query of ours shows as idle.
     */
    fun stale(query: Int, live: AgentState?): List<TerminalUpdate> {
        pending.remove(query)
        val next = when {
            pending.isNotEmpty() -> TerminalSessionState.AwaitUser
            live == AgentState.Busy -> TerminalSessionState.Thinking
            else -> TerminalSessionState.Idle
        }
        return endText() + item(TerminalContentKind.Answer, NOT_PENDING) + state(next)
    }

    /** The live session could not take the wearer's prompt (agentd's `session_live`): [text] is kept, marked unsent. */
    fun undelivered(text: String, why: String): List<TerminalUpdate> =
        endText() + item(TerminalContentKind.UserInput, "Not sent ($why): $text")

    private fun status(phase: Phase): List<TerminalUpdate> = when (phase) {
        Phase.Busy -> state(TerminalSessionState.Thinking)
        Phase.ThinkStart -> state(TerminalSessionState.Thinking) +
            TerminalUpdate.ThinkingWord(session, THINKING_WORDS[thinking++ % THINKING_WORDS.size])
        Phase.TextStart -> state(TerminalSessionState.Responding)
        Phase.TextEnd -> endText()
        Phase.Idle -> endText() + state(TerminalSessionState.Idle)
        Phase.ThinkEnd, Phase.Other -> emptyList()
    }

    private fun permission(e: TerminalEvent.PermissionRequest): List<TerminalUpdate> {
        val id = queryIds.next()
        pending[id] = Pending.Permission(e.options, e.toolUseId.ifBlank { null })
        val question = listOf("${e.toolName}: ${e.description}", e.detail.takeIf { it.isNotBlank() && it != e.description })
            .filterNotNull().joinToString("\n")
        return endText() + state(TerminalSessionState.AwaitUser) + item(TerminalContentKind.Query, question) +
            TerminalUpdate.Query(session, id, question, e.options.map { it.text })
    }

    /** One question at a time: the glasses' query has one question and one pick (multiSelect gets one pick too). */
    private fun questions(e: TerminalEvent.UserQuestion): List<TerminalUpdate> {
        if (e.questions.isEmpty()) return emptyList()
        return endText() + state(TerminalSessionState.AwaitUser) + ask(e.questions, 0, emptyMap(), e.toolUseId.ifBlank { null })
    }

    private fun ask(questions: List<AgentQuestion>, index: Int, answers: Map<String, String>, toolUseId: String?): List<TerminalUpdate> {
        val q = questions[index]
        val id = queryIds.next()
        pending[id] = Pending.Questions(questions, index, answers, toolUseId)
        val text = listOf(q.header, q.question).filter { it.isNotBlank() }.joinToString(": ")
        return item(TerminalContentKind.Query, text) + TerminalUpdate.Query(session, id, text, q.options)
    }

    private fun result(e: TerminalEvent.Result): List<TerminalUpdate> {
        val shown = when {
            !e.success -> e.text
            streamed -> ""
            else -> e.text
        }
        val out = (if (shown.isNotBlank()) appendText(shown) else emptyList()) + endText() + state(TerminalSessionState.Idle)
        streamed = false
        return out
    }

    private fun appendText(delta: String): List<TerminalUpdate> {
        val out = mutableListOf<TerminalUpdate>()
        val run = text ?: TextRun(nextContent(), "").also {
            text = it
            out += TerminalUpdate.Sync(session, begin = true)
        }
        streamed = true
        var rest = delta
        while (rest.isNotEmpty()) {
            val n = utf8Prefix(rest, MAX_CONTENT_BYTES - utf8Size(run.text))
            if (n == 0 && run.text.isNotEmpty()) {
                // This item is full: the next piece starts the next item.
                run.content = nextContent()
                run.text = ""
                continue
            }
            val take = if (n == 0) 1 else n
            run.text += rest.substring(0, take)
            rest = rest.substring(take)
            out += upsert(run.content, TerminalContentKind.AgentResult, run.text)
        }
        return out
    }

    private fun endText(): List<TerminalUpdate> {
        if (text == null) return emptyList()
        text = null
        return listOf(TerminalUpdate.Sync(session, begin = false))
    }

    private fun item(kind: TerminalContentKind, text: String): List<TerminalUpdate> = listOf(upsert(nextContent(), kind, text.truncated()))

    private fun upsert(content: Int, kind: TerminalContentKind, text: String) = TerminalUpdate.Upsert(session, content, kind, text.truncated())

    private fun state(s: TerminalSessionState): List<TerminalUpdate> = listOf(TerminalUpdate.State(session, s))

    private fun nextContent(): Int = ++lastContent

    private fun String.truncated(): String {
        if (utf8Size(this) <= MAX_CONTENT_BYTES) return this
        return substring(0, utf8Prefix(this, MAX_CONTENT_BYTES - utf8Size(ELLIPSIS))) + ELLIPSIS
    }

    private fun progressText(e: TerminalEvent.TaskProgress): String =
        "Tasks ${e.completed}/${e.total}" + if (e.current.isBlank()) "" else ": ${e.current}"

    private fun decisionText(d: String): String = when (d) {
        "allowed" -> "allowed"
        "always" -> "always allowed"
        "denied" -> "denied"
        EXPIRED -> "request expired"
        else -> d
    }

    companion object {
        /**
         * Ours: the text of one content item, after Even AI's 512 B REPLY limit (`PROTOCOL_NATIVE.md` §1.2). The
         * Terminal app's own limit is unknown; unverified on hardware.
         */
        const val MAX_CONTENT_BYTES = 512

        /** Ours: what the glasses animate while the agent thinks (even-terminal sends no words). */
        val THINKING_WORDS = listOf("Thinking", "Pondering", "Working", "Reasoning")

        /** agentd's `permission_result` decision for a hosted request denied after 30 min unanswered. */
        const val EXPIRED = "expired"

        private const val QUESTION_EXPIRED = "Question expired"
        private const val NOT_PENDING = "Request no longer pending"
        private const val ELLIPSIS = "…"
    }
}
