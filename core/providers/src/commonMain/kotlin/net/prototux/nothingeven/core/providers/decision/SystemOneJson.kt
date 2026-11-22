package net.prototux.nothingeven.core.providers.decision

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.prototux.nothingeven.core.providers.http.arr
import net.prototux.nothingeven.core.providers.http.num
import net.prototux.nothingeven.core.providers.http.obj
import net.prototux.nothingeven.core.providers.http.str
import kotlin.math.roundToInt

/**
 * The System One JSON dialect shared by Jev and Laya (`SP/research/jev_laya.md` §1: docs.typesafe.ai `api.md`,
 * Laya `README.md:957-1015`). Request: `{model?, state, questions: {name: {type, instructions, criteria?}}}`;
 * batch: `states` instead of `state`. Response: `{answers: {name: {...}}}`, batch `{results: [...]}`.
 *
 * Only Laya's choice answer is documented (`choice`, `probabilities`, `confidence`, `prediction_set`,
 * `abstain`, `route`); the score and noul fields are read from the names tried below, in order, unverified
 * against a running server.
 */
internal object SystemOneJson {
    private val NOUL_FIELDS = listOf("noul", "probability", "value", "answer")
    private val SCORE_FIELDS = listOf("score", "level", "value", "answer")
    private val CHOICE_FIELDS = listOf("choice", "label", "answer")
    private val YES = setOf("yes", "true", "1")
    private val NO = setOf("no", "false", "0")

    fun request(model: String?, state: JsonElement, questions: Map<String, Question>): JsonObject = buildJsonObject {
        model?.takeIf { it.isNotBlank() }?.let { put("model", it) }
        put("state", state)
        put("questions", encode(questions))
    }

    fun batchRequest(model: String?, states: List<JsonElement>, questions: Map<String, Question>): JsonObject = buildJsonObject {
        model?.takeIf { it.isNotBlank() }?.let { put("model", it) }
        put("states", JsonArray(states))
        put("questions", encode(questions))
    }

    /** Null when [body] holds no answers object. Unreadable single answers are left out. */
    fun answers(body: JsonElement, questions: Map<String, Question>): Map<String, Answer>? {
        val o = body.obj() ?: return null
        val answers = o["answers"].obj() ?: o.takeIf { it.keys.any { k -> k in questions } } ?: return null
        return questions.mapNotNull { (name, q) -> answers[name].obj()?.let { answer(it, q) }?.let { name to it } }.toMap()
    }

    /** Null unless [body] has exactly [count] readable results. */
    fun batchAnswers(body: JsonElement, questions: Map<String, Question>, count: Int): List<Map<String, Answer>>? {
        val results = body.obj()?.get("results").arr() ?: return null
        if (results.size != count) return null
        return results.map { answers(it, questions) ?: return null }
    }

    private fun encode(questions: Map<String, Question>) = buildJsonObject {
        for ((name, q) in questions) put(name, question(q))
    }

    private fun question(q: Question): JsonObject = buildJsonObject {
        when (q) {
            is Question.Choice -> {
                put("type", "choice")
                put("instructions", q.instructions)
                put("criteria", buildJsonObject { q.criteria.forEach { (label, meaning) -> put(label, meaning) } })
            }
            is Question.Score -> {
                put("type", "score")
                put("instructions", q.instructions)
                put("criteria", JsonArray(q.levels.map { JsonPrimitive(it) }))
            }
            is Question.Noul -> {
                put("type", "noul")
                put("instructions", q.instructions)
            }
        }
    }

    private fun answer(o: JsonObject, q: Question): Answer? {
        val meta = AnswerMeta(
            answerConfidence = o["answer_confidence"].num(),
            route = o["route"].str(),
            abstain = o["abstain"].str() == "true",
        )
        return when (q) {
            is Question.Choice -> CHOICE_FIELDS.firstNotNullOfOrNull { o[it].str() }?.takeIf { it in q.criteria }?.let { Answer.Choice(it, meta) }
            is Question.Score -> score(o, q)?.let { Answer.Score(it, meta) }
            is Question.Noul -> noul(o)?.let { Answer.Noul(it, meta) }
        }
    }

    /** A level number, or a level's description as the label. */
    private fun score(o: JsonObject, q: Question.Score): Int? {
        val n = SCORE_FIELDS.firstNotNullOfOrNull { o[it].num() }
        if (n != null) return n.roundToInt().coerceIn(0, q.levels.lastIndex.coerceAtLeast(0))
        val label = SCORE_FIELDS.firstNotNullOfOrNull { o[it].str() } ?: o["choice"].str()
        return label?.let { q.levels.indexOf(it) }?.takeIf { it >= 0 }
    }

    /** A probability, a `probabilities` map with a yes label, or a yes/no label. */
    private fun noul(o: JsonObject): Double? {
        NOUL_FIELDS.firstNotNullOfOrNull { o[it].num() }?.let { return it.coerceIn(0.0, 1.0) }
        o["probabilities"].obj()?.let { p -> YES.firstNotNullOfOrNull { p[it].num() }?.let { return it.coerceIn(0.0, 1.0) } }
        val label = (NOUL_FIELDS + "choice").firstNotNullOfOrNull { o[it].str() }?.lowercase() ?: return null
        return when (label) {
            in YES -> 1.0
            in NO -> 0.0
            else -> null
        }
    }
}
