package net.prototux.dotlens.core.features.brief

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import net.prototux.dotlens.core.features.conversate.CueWriter
import net.prototux.dotlens.core.providers.ProviderError
import net.prototux.dotlens.core.providers.ProviderResult
import net.prototux.dotlens.core.providers.llm.ChatMessage
import net.prototux.dotlens.core.providers.llm.ChatRequest
import net.prototux.dotlens.core.providers.llm.LlmProvider
import net.prototux.dotlens.core.providers.llm.Role
import net.prototux.dotlens.core.providers.llm.complete

/** The two model calls of a live brief: bring the brief up to date, and help when the wearer asks. */
internal class BriefWriter(private val llm: LlmProvider) {
    /** [heard]: only what was said since [brief] was written, so a long talk does not make the calls longer. */
    suspend fun update(brief: Brief, heard: String): ProviderResult<Brief> {
        val user = "Brief so far:\n${encode(brief)}\n\nNew speech:\n${heard.takeLast(HEARD_CHARS)}"
        return when (val r = ask(UPDATE, user)) {
            is ProviderResult.Failed -> r
            is ProviderResult.Ok -> parse(r.value)?.let { ProviderResult.Ok(it) }
                ?: ProviderResult.Failed(ProviderError.BadResponse("the model did not answer with a brief"))
        }
    }

    suspend fun help(ask: BriefAsk, brief: Brief, recent: String): ProviderResult<String> {
        val user = "Brief:\n${encode(brief)}\n\nLast words:\n${recent.takeLast(HEARD_CHARS)}"
        return when (val r = ask(if (ask == BriefAsk.Answer) ANSWER else RECAP, user)) {
            is ProviderResult.Failed -> r
            is ProviderResult.Ok -> ProviderResult.Ok(r.value.take(HELP_CHARS))
        }
    }

    private suspend fun ask(system: String, user: String): ProviderResult<String> = llm.complete(
        ChatRequest(listOf(ChatMessage(Role.System, system), ChatMessage(Role.User, user)), temperature = TEMPERATURE),
    )

    companion object {
        private const val TEMPERATURE = 0.2
        private const val HEARD_CHARS = 6000
        private const val HELP_CHARS = 280
        private const val MAX_ITEMS = 4
        private const val ITEM_CHARS = 80

        private const val UPDATE =
            "You keep a running brief of a live conversation for one participant, the wearer of smart glasses. The " +
                "transcript has no speaker names and may contain recognition errors. Update the brief with the new speech. " +
                "Answer with JSON only: {\"topic\": \"\", \"questions\": [], \"promises\": [], \"facts\": []}. " +
                "topic: what the talk is about now, at most 6 words. questions: questions still open that the wearer is " +
                "expected to answer. promises: who will do what, by when. facts: names, numbers, dates and places worth " +
                "remembering. At most 4 entries per list, at most 8 words each, the most useful first. Keep the exact wording " +
                "of entries that still hold, drop those that are settled, and never invent anything. Use the language spoken."

        private const val ANSWER =
            "The wearer of smart glasses is in a live conversation and asks for help right now. Write what they could say " +
                "next: answer the last open question if there is one. At most 30 words, plain text, ready to be spoken, in " +
                "the language of the conversation. If you do not know a fact, say so instead of inventing it."

        private const val RECAP =
            "The wearer of smart glasses lost track of a live conversation. Tell them what was just said and what is " +
                "expected of them. At most 40 words, plain text, in the language of the conversation. Do not invent anything."

        /** Null when [raw] holds no JSON object; wrong or missing fields count as empty. */
        fun parse(raw: String): Brief? {
            val o = CueWriter.jsonObjectIn(raw) ?: return null
            return Brief(o["topic"].text(), o.items("questions"), o.items("promises"), o.items("facts"))
        }

        private fun encode(b: Brief): String = Json.encodeToString(
            JsonObject.serializer(),
            buildJsonObject {
                put("topic", b.topic)
                putJsonArray("questions") { b.questions.forEach { add(it) } }
                putJsonArray("promises") { b.promises.forEach { add(it) } }
                putJsonArray("facts") { b.facts.forEach { add(it) } }
            },
        )

        private fun JsonObject.items(key: String): List<String> =
            (get(key) as? JsonArray).orEmpty().map { it.text() }.filter { it.isNotEmpty() }.distinct().take(MAX_ITEMS)

        private fun kotlinx.serialization.json.JsonElement?.text(): String =
            (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content.orEmpty().replace(Regex("\\s+"), " ").trim().take(ITEM_CHARS)
    }
}
