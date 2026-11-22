package net.prototux.nothingeven.cli.hwcheck

import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

enum class StepOutcome { Ok, Failed, Skipped }

/** One step of the guided check: what happened and, for the wearer's checks, what they answered. */
data class StepResult(val name: String, val outcome: StepOutcome, val at: Duration, val detail: String? = null)

/** What the glasses said about themselves at the end (or when the check stopped). */
data class GlassesFacts(
    /** `32` of `Even G2_32_L_…`; null when the pairing came from the saved file. */
    val pairKey: String?,
    /** `saved` (the desktop app's pairing.json) or `scan`. */
    val source: String,
    val left: String?,
    val right: String?,
    val firmware: Map<String, String> = emptyMap(),
    val battery: Map<String, Int> = emptyMap(),
    val charging: Boolean? = null,
    val wearing: Boolean? = null,
)

/** Pass: every check passed. Fail: one failed. Incomplete: none failed but some were skipped or not reached. */
enum class CheckResult { Pass, Fail, Incomplete }

/**
 * The `ne hwcheck` report: a JSON file the user may attach to a bug report. Everything in it goes through
 * [Scrub] (addresses keep their last two bytes); unknown frames are counted, never copied. The format string
 * changes when a field changes meaning.
 */
data class HwCheckReport(
    val createdAt: Instant,
    val options: HwCheckOptions,
    val walkTest: Boolean,
    val host: Map<String, String>,
    val glasses: GlassesFacts?,
    val steps: List<StepResult>,
    val links: List<LensSummary>,
    val transitions: List<Transition>,
    val unknownFrames: Map<String, Int>,
    val result: CheckResult,
    val reasons: List<String>,
) {
    fun toJson(): String = PRETTY.encodeToString(JsonElement.serializer(), scrub(json()))

    private fun json(): JsonObject = buildJsonObject {
        put("format", FORMAT)
        put("created_at", createdAt.toString())
        put("result", result.name.lowercase())
        putJsonArray("reasons") { reasons.forEach { add(JsonPrimitive(it)) } }
        putJsonObject("options") {
            put("hold_s", options.hold.inWholeSeconds)
            put("scan_s", options.scan.inWholeSeconds)
            put("rescan", options.rescan)
            put("adapter", options.adapter)
            put("walk_test", walkTest)
        }
        put("host", JsonObject(host.mapValues { JsonPrimitive(it.value) }))
        put("glasses", glasses?.let(::glassesJson) ?: JsonNull)
        putJsonArray("steps") { steps.forEach { add(stepJson(it)) } }
        putJsonArray("links") { links.forEach { add(lensJson(it)) } }
        put("transitions_dropped", (transitions.size - MAX_TRANSITIONS).coerceAtLeast(0))
        putJsonArray("transitions") { transitions.takeLast(MAX_TRANSITIONS).forEach { add(transitionJson(it)) } }
        put("unknown_frames", JsonObject(unknownFrames.mapValues { JsonPrimitive(it.value) }))
    }

    private fun glassesJson(g: GlassesFacts) = buildJsonObject {
        put("pair_key", g.pairKey)
        put("source", g.source)
        put("left", g.left)
        put("right", g.right)
        put("firmware", JsonObject(g.firmware.mapValues { JsonPrimitive(it.value) }))
        put("battery", JsonObject(g.battery.mapValues { JsonPrimitive(it.value) }))
        put("charging", g.charging)
        put("wearing", g.wearing)
    }

    private fun stepJson(s: StepResult) = buildJsonObject {
        put("name", s.name)
        put("outcome", s.outcome.name.lowercase())
        put("t_s", seconds(s.at))
        put("detail", s.detail)
    }

    private fun lensJson(l: LensSummary) = buildJsonObject {
        put("lens", l.lens)
        put("mtu", l.mtu)
        put("phy", l.phy)
        put("acks", l.acks)
        put("ack_p50_ms", l.ackP50Ms)
        put("ack_p95_ms", l.ackP95Ms)
        put("ack_max_ms", l.ackMaxMs)
        put("unmatched_acks", l.unmatchedAcks)
        put("write_failures", l.writeFailures)
        put("worst_bad_ticks", l.worstBadTicks)
        put("recoveries", JsonObject(l.recoveries.mapValues { JsonPrimitive(it.value) }))
        put("reconnects_ms", buildJsonArray { l.reconnectsMs.forEach { add(JsonPrimitive(it)) } })
    }

    private fun transitionJson(t: Transition) = buildJsonObject {
        put("t_s", seconds(t.at))
        put("lens", t.lens)
        put("from", t.from)
        put("to", t.to)
        put("reason", t.reason)
    }

    companion object {
        const val FORMAT = "nothingeven-hwcheck/1"

        /** A drop-and-reconnect loop could log thousands; the last ones say the most. */
        const val MAX_TRANSITIONS = 500

        private val PRETTY = Json { prettyPrint = true }

        private fun seconds(d: Duration): Double = d.inWholeMilliseconds / 1000.0

        /** Every string in the tree through [Scrub.text]. */
        internal fun scrub(e: JsonElement): JsonElement = when (e) {
            is JsonObject -> JsonObject(e.mapValues { scrub(it.value) })
            is JsonArray -> JsonArray(e.map(::scrub))
            // JsonNull is a JsonPrimitive that is not a string.
            is JsonPrimitive -> if (e.isString) JsonPrimitive(Scrub.text(e.content)) else e
        }
    }
}
