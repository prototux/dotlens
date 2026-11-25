package net.prototux.nothingeven.core.providers.http

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

// Safe accessors: kotlinx `jsonPrimitive`/`jsonObject` throw on the wrong shape, and server JSON is untrusted.

internal fun JsonElement?.obj(): JsonObject? = this as? JsonObject

internal fun JsonElement?.arr(): JsonArray? = this as? JsonArray

internal fun JsonElement?.prim(): JsonPrimitive? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }

/** A number, or a string holding one (`"12.5"`), as v1 accepted both. */
internal fun JsonElement?.num(): Double? = prim()?.doubleOrNull?.takeIf { it.isFinite() }

internal fun JsonElement?.int(): Int? = num()?.takeIf { it == kotlin.math.floor(it) && it in Int.MIN_VALUE.toDouble()..Int.MAX_VALUE.toDouble() }?.toInt()

internal fun JsonElement?.str(): String? = prim()?.content
