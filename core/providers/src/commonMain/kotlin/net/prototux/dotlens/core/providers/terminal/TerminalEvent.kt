package net.prototux.nothingeven.core.providers.terminal

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import net.prototux.nothingeven.core.providers.http.arr
import net.prototux.nothingeven.core.providers.http.int
import net.prototux.nothingeven.core.providers.http.obj
import net.prototux.nothingeven.core.providers.http.parseJson
import net.prototux.nothingeven.core.providers.http.prim
import net.prototux.nothingeven.core.providers.http.str

/** `status.state` of even-terminal (api doc §4). */
enum class Phase { Busy, Idle, ThinkStart, ThinkEnd, TextStart, TextEnd, Other }

data class PermissionOption(val text: String, val key: String)

/** One `AskUserQuestion` question; [options] are the option labels. */
data class AgentQuestion(val question: String, val header: String, val multiSelect: Boolean, val options: List<String>)

/** The client-facing message vocabulary of even-terminal's `/api/events` (api doc §4 table). */
sealed interface TerminalEvent {
    data class Status(val phase: Phase) : TerminalEvent
    data class UserPrompt(val text: String) : TerminalEvent
    data class TextDelta(val text: String) : TerminalEvent
    data class ToolStart(val name: String, val toolId: String) : TerminalEvent
    data class ToolEnd(val name: String, val toolId: String, val summary: String) : TerminalEvent
    data class TaskProgress(val completed: Int, val total: Int, val current: String) : TerminalEvent

    data class PermissionRequest(
        val toolName: String,
        val description: String,
        val detail: String,
        val toolUseId: String,
        val options: List<PermissionOption>,
    ) : TerminalEvent

    /** [decision]: `allowed`, `always` or `denied`. */
    data class PermissionResult(val toolName: String, val summary: String, val decision: String) : TerminalEvent
    data class UserQuestion(val questions: List<AgentQuestion>, val toolUseId: String) : TerminalEvent
    data class QuestionAnswer(val answers: Map<String, String>) : TerminalEvent
    data class Notification(val title: String, val message: String) : TerminalEvent

    /** The turn ended; [text] is the final answer, or the error ("Interrupted by user") when not [success]. */
    data class Result(val success: Boolean, val text: String) : TerminalEvent
    data class Error(val message: String) : TerminalEvent

    /** A type this client does not act on (`running_stats`, newer ones). */
    data class Other(val type: String) : TerminalEvent
}

/** Parses one SSE `data` payload; null when it is not a JSON object with a `type`. */
internal object TerminalEvents {
    fun parse(data: String): TerminalEvent? {
        val o = try {
            parseJson(data).obj()
        } catch (e: SerializationException) {
            null
        } ?: return null
        val type = o["type"].str() ?: return null
        return when (type) {
            "status" -> TerminalEvent.Status(phase(o.text("state")))
            "user_prompt" -> TerminalEvent.UserPrompt(o.text("text"))
            "text_delta" -> TerminalEvent.TextDelta(o.text("text"))
            "tool_start" -> TerminalEvent.ToolStart(o.text("name"), o.text("toolId"))
            "tool_end" -> TerminalEvent.ToolEnd(o.text("name"), o.text("toolId"), o.text("summary"))
            "task_progress" -> TerminalEvent.TaskProgress(o["completed"].int() ?: 0, o["total"].int() ?: 0, o.text("current"))
            "permission_request" -> TerminalEvent.PermissionRequest(
                o.text("toolName"), o.text("description"), detail(o["detail"]), o.text("toolUseId"),
                o["options"].arr().orEmpty().mapNotNull { e ->
                    val opt = e.obj() ?: return@mapNotNull null
                    val key = opt["key"].str() ?: return@mapNotNull null
                    PermissionOption(opt.text("text").ifBlank { key }, key)
                },
            )
            "permission_result" -> TerminalEvent.PermissionResult(o.text("toolName"), o.text("summary"), o.text("decision"))
            "user_question" -> TerminalEvent.UserQuestion(o["questions"].arr().orEmpty().mapNotNull { question(it) }, o.text("toolUseId"))
            "question_answer" -> TerminalEvent.QuestionAnswer(
                o["answers"].obj().orEmpty().mapNotNull { (k, v) -> v.str()?.let { k to it } }.toMap(),
            )
            "notification" -> TerminalEvent.Notification(o.text("title"), o.text("message"))
            "result" -> TerminalEvent.Result(o["success"].prim()?.booleanOrNull ?: false, o.text("text"))
            "error" -> TerminalEvent.Error(o.text("message"))
            else -> TerminalEvent.Other(type)
        }
    }

    /** The wire `type` an event was parsed from. */
    fun type(e: TerminalEvent): String = when (e) {
        is TerminalEvent.Status -> "status"
        is TerminalEvent.UserPrompt -> "user_prompt"
        is TerminalEvent.TextDelta -> "text_delta"
        is TerminalEvent.ToolStart -> "tool_start"
        is TerminalEvent.ToolEnd -> "tool_end"
        is TerminalEvent.TaskProgress -> "task_progress"
        is TerminalEvent.PermissionRequest -> "permission_request"
        is TerminalEvent.PermissionResult -> "permission_result"
        is TerminalEvent.UserQuestion -> "user_question"
        is TerminalEvent.QuestionAnswer -> "question_answer"
        is TerminalEvent.Notification -> "notification"
        is TerminalEvent.Result -> "result"
        is TerminalEvent.Error -> "error"
        is TerminalEvent.Other -> e.type
    }

    private fun phase(s: String): Phase = when (s) {
        "busy" -> Phase.Busy
        "idle" -> Phase.Idle
        "think_start" -> Phase.ThinkStart
        "think_end" -> Phase.ThinkEnd
        "text_start" -> Phase.TextStart
        "text_end" -> Phase.TextEnd
        else -> Phase.Other
    }

    private fun question(e: JsonElement): AgentQuestion? {
        val q = e.obj() ?: return null
        val text = q["question"].str() ?: return null
        val options = q["options"].arr().orEmpty().mapNotNull { it.obj()?.get("label").str() }
        return AgentQuestion(text, q.text("header"), q["multiSelect"].prim()?.booleanOrNull ?: false, options)
    }

    /** `detail` is a string in the api doc; an object is shown as its JSON rather than dropped. */
    private fun detail(e: JsonElement?): String = e.str() ?: (e.obj() ?: e.arr())?.toString().orEmpty()

    private fun JsonObject.text(key: String): String = this[key].str().orEmpty()
}
