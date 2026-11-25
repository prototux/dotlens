package net.prototux.nothingeven.ui.graph

/** A lookup's answer (a search, a listing): the value, or why there is none. Never thrown. */
sealed interface Loaded<out T> {
    data class Ok<T>(val value: T) : Loaded<T>
    data class Failed(val outcome: Outcome) : Loaded<Nothing>
}
