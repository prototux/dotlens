package net.prototux.nothingeven.ui.graph

/**
 * The hardware test kit's debug bundle (D43): link metrics, unknown frames, logs and versions, never a secret.
 * The platform writes it where the user can pick it up (Android: Downloads; desktop: the data directory).
 */
fun interface DebugBundle {
    /** [Outcome.Ok.detail] names where the bundle went. Never throws. */
    suspend fun export(): Outcome
}
