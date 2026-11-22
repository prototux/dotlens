package net.prototux.nothingeven.core.providers.stocks

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Resolves a dotted path such as `chart.result.0.meta.price` in parsed JSON: a segment is an object key, or an
 * array index when the current value is an array. Ported from evenapp v1 `backends/Http.kt` jsonPath (and
 * python `_dig`); an empty path returns the root, a missing step returns null.
 */
internal fun pick(root: JsonElement?, path: String): JsonElement? {
    var cur = root
    for (segment in path.split('.').filter { it.isNotEmpty() }) {
        cur = when (cur) {
            is JsonObject -> cur[segment]
            is JsonArray -> segment.toIntOrNull()?.let { cur.getOrNull(it) }
            else -> null
        }
    }
    return cur
}
