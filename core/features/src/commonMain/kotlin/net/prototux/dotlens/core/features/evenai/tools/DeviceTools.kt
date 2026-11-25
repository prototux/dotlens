package net.prototux.nothingeven.core.features.evenai.tools

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

enum class ParamType { Integer, Boolean, Text }

data class ToolParam(
    val name: String,
    val type: ParamType,
    val description: String,
    val required: Boolean = false,
    val min: Int? = null,
    val max: Int? = null,
    val choices: List<String> = emptyList(),
)

/**
 * One action the assistant's model may call (lapin `hello.tools`, OpenAI `tools`). [silent]: the effect is
 * visible on the glasses, so no spoken answer is needed (v1 `SILENT`); [confirm]: ask before running.
 */
data class ToolSpec(
    val name: String,
    val description: String,
    val params: List<ToolParam> = emptyList(),
    val silent: Boolean = false,
    val confirm: Boolean = false,
)

/**
 * A call's arguments as JSON scalars rendered to text (`60`, `true`, `"milk"` -> `milk`); none of the tools
 * takes nested values. Getters return null for a missing or unreadable value.
 */
class ToolArgs(private val values: Map<String, String> = emptyMap()) {
    fun text(key: String): String? = values[key]?.trim()?.takeIf { it.isNotEmpty() }

    fun int(key: String): Int? = values[key]?.trim()?.let { it.toIntOrNull() ?: it.toDoubleOrNull()?.toInt() }

    fun bool(key: String): Boolean? = when (values[key]?.trim()?.lowercase()) {
        "true", "1", "yes", "on" -> true
        "false", "0", "no", "off" -> false
        else -> null
    }

    fun has(key: String): Boolean = key in values

    override fun equals(other: Any?): Boolean = other is ToolArgs && other.values == values
    override fun hashCode(): Int = values.hashCode()
    override fun toString(): String = "ToolArgs(${values.keys})"

    /** Numbers and booleans as JSON literals, everything else as a string (lapin and OpenAI tool arguments). */
    fun toJson(): JsonObject = JsonObject(values.mapValues { (_, v) -> literal(v) ?: JsonPrimitive(v) })

    companion object {
        fun of(vararg pairs: Pair<String, Any>): ToolArgs = ToolArgs(pairs.associate { (k, v) -> k to v.toString() })

        /** A model's arguments; nested values keep their JSON text (no tool takes one). */
        fun fromJson(obj: JsonObject): ToolArgs =
            ToolArgs(obj.mapValues { (_, v) -> (v as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content ?: v.toString() })

        /** The raw argument text a model sent; models do emit invalid JSON, which reads as no arguments. */
        fun parse(text: String): ToolArgs =
            runCatching { Json.parseToJsonElement(text.ifBlank { "{}" }) as? JsonObject }.getOrNull()?.let(::fromJson) ?: ToolArgs()

        private fun literal(v: String): JsonPrimitive? = when {
            v == "true" || v == "false" -> JsonPrimitive(v.toBoolean())
            v.toLongOrNull() != null -> JsonPrimitive(v.toLong())
            else -> null
        }
    }
}

/** [text] is a short factual English line the model words its answer from (v1 tool results). */
data class ToolResult(val ok: Boolean, val text: String) {
    companion object {
        fun ok(text: String) = ToolResult(true, text)
        fun error(text: String) = ToolResult(false, text)
    }
}

/** The actions a backend may run on the glasses and the phone during one turn. */
interface DeviceTools {
    val specs: List<ToolSpec>

    /** Never throws: an unknown tool or a failure is an error result the model can read. */
    suspend fun call(name: String, args: ToolArgs): ToolResult

    fun has(name: String): Boolean = specs.any { it.name == name }

    companion object {
        val NONE: DeviceTools = object : DeviceTools {
            override val specs: List<ToolSpec> = emptyList()
            override suspend fun call(name: String, args: ToolArgs) = ToolResult.error("no device tools here")
        }
    }
}
