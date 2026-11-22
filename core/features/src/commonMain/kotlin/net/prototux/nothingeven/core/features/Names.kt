package net.prototux.nothingeven.core.features

/** `EvenAi` -> `even_ai`, `TapThenLongPress` -> `tap_then_long_press`: enum names as config values. */
internal fun Enum<*>.configName(): String =
    name.flatMapIndexed { i, c -> if (c.isUpperCase() && i > 0) listOf('_', c.lowercaseChar()) else listOf(c.lowercaseChar()) }
        .joinToString("")

internal inline fun <reified E : Enum<E>> configNames(): List<String> = enumValues<E>().map { it.configName() }

internal inline fun <reified E : Enum<E>> fromConfigName(s: String): E? = enumValues<E>().firstOrNull { it.configName() == s }
