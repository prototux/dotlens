package net.prototux.nothingeven.core.features.conversate

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import net.prototux.nothingeven.core.device.conversate.CueKind
import net.prototux.nothingeven.core.features.conversate.engine.CueRequest
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.llm.ChatMessage
import net.prototux.nothingeven.core.providers.llm.ChatRequest
import net.prototux.nothingeven.core.providers.llm.LlmProvider
import net.prototux.nothingeven.core.providers.llm.Role
import net.prototux.nothingeven.core.providers.llm.complete

/** A cue's text as the model wrote it, with the knowledge-base passages it says it used. */
data class CueText(val title: String, val text: String, val citations: List<KbSnippet>)

/**
 * One model call for one request the engine already classified (v1 `Conversate._make_cue`): the kind's prompt, the
 * transcript tail, the trigger words, the prep note and up to a few knowledge-base passages, numbered so the
 * model can cite them. `{}` or an empty text means "nothing useful".
 */
class CueWriter(private val llm: LlmProvider, private val temperature: Double = TEMPERATURE) {
    /** Ok(null) when the model had nothing useful to say. */
    suspend fun write(request: CueRequest, note: PrepNoteDoc?, snippets: List<KbSnippet>): ProviderResult<CueText?> {
        val system = (Prompts.CUE[request.kind] ?: Prompts.CUE.getValue(CueKind.Knowledge)) + " " + Prompts.CUE_FORMAT +
            if (snippets.isEmpty()) "" else " " + Prompts.CUE_SOURCES
        val chat = ChatRequest(
            listOf(ChatMessage(Role.System, system), ChatMessage(Role.User, userMessage(request, note, snippets))),
            temperature = temperature,
        )
        return when (val r = llm.complete(chat)) {
            is ProviderResult.Failed -> r
            is ProviderResult.Ok -> ProviderResult.Ok(parse(r.value, snippets))
        }
    }

    internal fun userMessage(request: CueRequest, note: PrepNoteDoc?, snippets: List<KbSnippet>): String = buildString {
        append(request.context)
        if (request.trigger.isNotEmpty()) append("\n\nFocus on: ").append(request.trigger.joinToString(", "))
        if (note != null) append("\n\nThe wearer's prep note \"").append(note.title).append("\":\n").append(note.body.take(NOTE_CHARS))
        if (snippets.isNotEmpty()) {
            append("\n\nNotes:")
            snippets.forEachIndexed { i, s -> append("\n[").append(i + 1).append("] ").append(s.citation).append(": ").append(s.text) }
        }
    }

    companion object {
        /** v1's cue temperature. */
        const val TEMPERATURE = 0.3

        /** v1 cuts a cue title at 40 characters. */
        const val TITLE_CHARS = 40

        /** Ours: enough of a prep note for context without drowning the transcript. */
        const val NOTE_CHARS = 1500

        /** The JSON object in [raw] (models wrap it in prose or code fences); null for `{}` or no text. */
        fun parse(raw: String, snippets: List<KbSnippet>): CueText? {
            val o = jsonObjectIn(raw) ?: return null
            val text = o.text("text")
            if (text.isEmpty()) return null
            val title = o.text("title").take(TITLE_CHARS)
            val cited = (o["sources"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.intOrNull }
                .mapNotNull { snippets.getOrNull(it - 1) }.distinct()
            return CueText(title, text, cited)
        }

        internal fun jsonObjectIn(raw: String): JsonObject? {
            val start = raw.indexOf('{')
            val end = raw.lastIndexOf('}')
            if (start < 0 || end <= start) return null
            return try {
                Json.parseToJsonElement(raw.substring(start, end + 1)) as? JsonObject
            } catch (e: IllegalArgumentException) {
                // SerializationException is an IllegalArgumentException: the model wrote broken JSON.
                null
            }
        }

        private fun JsonObject.text(key: String): String =
            (get(key) as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.trim().orEmpty()
    }
}
