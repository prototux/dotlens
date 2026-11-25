package net.prototux.nothingeven.core.features.conversate

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.conversate.SpeakerTurn
import net.prototux.nothingeven.core.providers.llm.ChatMessage
import net.prototux.nothingeven.core.providers.llm.ChatRequest
import net.prototux.nothingeven.core.providers.llm.LlmProvider
import net.prototux.nothingeven.core.providers.llm.Role
import net.prototux.nothingeven.core.providers.llm.complete
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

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

    companion object {
        /** [toJson]'s format back (the `insights_json` column); null when it is not that JSON. */
        fun fromJson(json: String): SessionInsights? {
            val o = try {
                Json.parseToJsonElement(json) as? JsonObject
            } catch (e: SerializationException) {
                null
            } ?: return null
            val talk = (o["talk"] as? JsonObject)?.let { t ->
                val shares = (t["shares"] as? JsonObject).orEmpty().mapNotNull { (k, v) -> (v as? JsonPrimitive)?.doubleOrNull?.let { k to it } }.toMap()
                TalkRatio(shares, (t["wearer"] as? JsonPrimitive)?.doubleOrNull)
            }
            return SessionInsights(
                topics = o.strings("topics"),
                questions = o.strings("questions"),
                actionItems = (o["action_items"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.actionItem() },
                talk = talk,
                summaries = (o["summaries"] as? JsonArray).orEmpty().mapNotNull { e ->
                    val s = e as? JsonObject ?: return@mapNotNull null
                    val at = (s["at_s"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
                    s.text("text")?.let { MidSummary(at.seconds, it) }
                },
            )
        }

        private fun JsonObject.strings(key: String): List<String> = (this[key] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

        private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

        private fun JsonObject.actionItem(): ActionItem? = text("text")?.let { ActionItem(it, text("owner"), text("due")) }
    }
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
