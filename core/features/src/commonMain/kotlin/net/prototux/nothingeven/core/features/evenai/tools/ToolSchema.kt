package net.prototux.nothingeven.core.features.evenai.tools

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** The JSON Schema `parameters` object for OpenAI `tools` and lapin `hello.tools` (docs/LAPIN.md §2). */
fun ToolSpec.parametersSchema(): JsonObject = buildJsonObject {
    put("type", "object")
    putJsonObject("properties") {
        for (p in params) putJsonObject(p.name) {
            put("type", p.type.jsonType())
            put("description", p.description)
            p.min?.let { put("minimum", it) }
            p.max?.let { put("maximum", it) }
            if (p.choices.isNotEmpty()) put("enum", JsonArray(p.choices.map(::JsonPrimitive)))
        }
    }
    put("required", JsonArray(params.filter { it.required }.map { JsonPrimitive(it.name) }))
}

private fun ParamType.jsonType(): String = when (this) {
    ParamType.Integer -> "integer"
    ParamType.Boolean -> "boolean"
    ParamType.Text -> "string"
}
