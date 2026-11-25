package net.prototux.nothingeven.core.features.conversate.eval

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * A labelled conversation to replay (PLAN §6 "Conversate eval"). The JSON format, ours:
 * ```json
 * {"name": "stand-up", "answer_latency_s": 1.5,
 *  "segments": [{"at": 12.9, "text": "so who presents it?", "label": "question"},
 *               {"at": 16.2, "text": "I think Marek volunteered"}],
 *  "pauses": [{"at": 19.5, "silence": 3.1}]}
 * ```
 * `at` is seconds from the start; `label` is the cue a human would want right after that segment:
 * `question`, `knowledge`, `people`, `suggest`, `fact_check` or `none` (the default). `pauses` are silence
 * ticks for the "what to say next" path; `answer_latency_s` is how long writing a cue takes (default 1.5 s).
 */
data class EvalTranscript(
    val name: String,
    val segments: List<EvalSegment>,
    val pauses: List<EvalPause> = emptyList(),
    val answerLatency: Duration = DEFAULT_LATENCY,
) {
    companion object {
        const val NONE = "none"
        val LABELS = setOf("question", "knowledge", "people", "suggest", "fact_check", NONE)
        val DEFAULT_LATENCY: Duration = 1500.milliseconds

        /** Throws [IllegalArgumentException] naming what is wrong. */
        fun parse(json: String): EvalTranscript {
            val element = try {
                Json.parseToJsonElement(json)
            } catch (e: IllegalArgumentException) {
                throw IllegalArgumentException("not JSON: ${e.message}", e)
            }
            val root = element as? JsonObject ?: throw IllegalArgumentException("the transcript must be a JSON object")
            val segments = (root["segments"] as? JsonArray ?: throw IllegalArgumentException("no \"segments\" list"))
                .mapIndexed { i, e -> segment(i, e) }
            require(segments.zipWithNext().all { (a, b) -> a.at <= b.at }) { "segments must be in time order" }
            val pauses = (root["pauses"] as? JsonArray).orEmpty().mapIndexed { i, e ->
                val o = e as? JsonObject ?: throw IllegalArgumentException("pause $i is not an object")
                EvalPause(seconds(o, "at", "pause $i"), seconds(o, "silence", "pause $i"))
            }
            val latency = (root["answer_latency_s"] as? JsonPrimitive)?.doubleOrNull?.let { (it * 1000).toLong().milliseconds }
            return EvalTranscript(text(root["name"]) ?: "transcript", segments, pauses.sortedBy { it.at }, latency ?: DEFAULT_LATENCY)
        }

        private fun segment(i: Int, e: JsonElement): EvalSegment {
            val o = e as? JsonObject ?: throw IllegalArgumentException("segment $i is not an object")
            val text = text(o["text"]) ?: throw IllegalArgumentException("segment $i has no text")
            val label = text(o["label"]) ?: NONE
            require(label in LABELS) { "segment $i: label '$label' is not one of $LABELS" }
            return EvalSegment(seconds(o, "at", "segment $i"), text, label)
        }

        private fun seconds(o: JsonObject, key: String, what: String): Duration {
            val v = (o[key] as? JsonPrimitive)?.doubleOrNull ?: throw IllegalArgumentException("$what has no number \"$key\"")
            require(v >= 0.0 && v.isFinite()) { "$what: \"$key\" must be a non-negative number" }
            return (v * 1000).toLong().milliseconds
        }

        private fun text(e: JsonElement?): String? = (e as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
    }
}

data class EvalSegment(val at: Duration, val text: String, val label: String = EvalTranscript.NONE)

data class EvalPause(val at: Duration, val silence: Duration = 3.seconds)
