package net.prototux.nothingeven.core.features.conversate

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.conversate.SpeakerTurn
import net.prototux.nothingeven.core.providers.llm.ChatMessage
import net.prototux.nothingeven.core.providers.llm.ChatRequest
import net.prototux.nothingeven.core.providers.llm.LlmProvider
import net.prototux.nothingeven.core.providers.llm.Role
import net.prototux.nothingeven.core.providers.llm.complete
import kotlin.time.Duration

/** Who talked how much: each speaker's share of the speech, and the wearer's when the turns say who that is. */
data class TalkRatio(val shares: Map<String, Double>, val wearer: Double?) {
    companion object {
        /** Null without turns: no diarisation, no talk ratio (PLAN §4b). */
        fun of(turns: List<SpeakerTurn>): TalkRatio? {
            val total = turns.fold(Duration.ZERO) { sum, t -> sum + t.length }
            if (turns.isEmpty() || total <= Duration.ZERO) return null
            val shares = turns.groupBy { it.speaker }.mapValues { (_, ts) -> ts.fold(Duration.ZERO) { s, t -> s + t.length } / total }
            val wearerKnown = turns.any { it.wearer != null }
            val wearer = if (wearerKnown) turns.filter { it.wearer == true }.fold(Duration.ZERO) { s, t -> s + t.length } / total else null
            return TalkRatio(shares, wearer)
        }
    }
}

/** A short summary written while the session ran, at [at] (session time). */
data class MidSummary(val at: Duration, val text: String)

/** Conversate's post-session insights (2.4.1 "Pro" insights, from the user's own model and without a quota). */
data class SessionInsights(
    val topics: List<String> = emptyList(),
    val questions: List<String> = emptyList(),
    val actionItems: List<ActionItem> = emptyList(),
    val talk: TalkRatio? = null,
    val summaries: List<MidSummary> = emptyList(),
) {
    fun toJson(): String = buildJsonObject {
        put("topics", strings(topics))
        put("questions", strings(questions))
        put("action_items", buildJsonArray {
            actionItems.forEach { a ->
                add(buildJsonObject {
                    put("text", a.text)
                    put("owner", a.owner?.let { JsonPrimitive(it) } ?: JsonNull)
                    put("due", a.due?.let { JsonPrimitive(it) } ?: JsonNull)
                })
            }
        })
        talk?.let { t ->
            put("talk", buildJsonObject {
                put("shares", buildJsonObject { t.shares.forEach { (speaker, share) -> put(speaker, share) } })
                put("wearer", t.wearer?.let { JsonPrimitive(it) } ?: JsonNull)
            })
        }
        put("summaries", buildJsonArray {
            summaries.forEach { s -> add(buildJsonObject { put("at_s", s.at.inWholeSeconds); put("text", s.text) }) }
        })
    }.toString()

    private fun strings(items: List<String>) = JsonArray(items.map { JsonPrimitive(it) })
}

/** The model calls after (and during) a session: summaries and insights. */
class InsightWriter(private val llm: LlmProvider) {
    suspend fun summary(prompt: String, transcript: String): ProviderResult<String> =
        llm.complete(ChatRequest(listOf(ChatMessage(Role.System, prompt), ChatMessage(Role.User, transcript.takeLast(TRANSCRIPT_CHARS)))))

    /**
     * Topics, questions and action items. Questions also come from the transcript itself (every line that ends with a
     * question mark) when the model lists none or fails, so a dead model still leaves the questions asked.
     */
    suspend fun insights(transcript: String, localQuestions: List<String>): ProviderResult<SessionInsights> {
        val r = llm.complete(ChatRequest(listOf(ChatMessage(Role.System, Prompts.INSIGHTS), ChatMessage(Role.User, transcript.takeLast(TRANSCRIPT_CHARS)))))
        if (r is ProviderResult.Failed) return r
        val o = CueWriter.jsonObjectIn((r as ProviderResult.Ok).value) ?: return ProviderResult.Ok(SessionInsights(questions = localQuestions))
        val questions = texts(o["questions"]).ifEmpty { localQuestions }
        return ProviderResult.Ok(SessionInsights(texts(o["topics"]), questions, actionItems(o["action_items"])))
    }

    private fun texts(e: JsonElement?): List<String> = (e as? JsonArray).orEmpty().mapNotNull(::text)

    private fun actionItems(e: JsonElement?): List<ActionItem> = (e as? JsonArray).orEmpty().mapNotNull { item ->
        when (item) {
            is JsonObject -> text(item["text"])?.let { ActionItem(it, text(item["owner"]), text(item["due"])) }
            else -> text(item)?.let { ActionItem(it) }
        }
    }

    /** A non-blank string value, trimmed. */
    private fun text(e: JsonElement?): String? =
        (e as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }

    companion object {
        /** v1 summarises the last 12000 characters (`conversate.py` `_save`). */
        const val TRANSCRIPT_CHARS = 12_000
    }
}
