package net.prototux.nothingeven.core.device

import kotlinx.coroutines.flow.Flow

/** What the wearer did in the device's Transcribe app. */
sealed interface TranscribeRequest {
    data object Opened : TranscribeRequest
    data object Paused : TranscribeRequest
    data object Resumed : TranscribeRequest
    data object Closed : TranscribeRequest
}

/** The device's native live-caption app: the phone hears and shows what was said. */
interface TranscribePort : Port {
    val requests: Flow<TranscribeRequest>

    suspend fun open(): PortResult

    /** One caption: [final] false is a growing line the next call replaces. */
    suspend fun caption(text: String, final: Boolean): PortResult

    suspend fun close(): PortResult

    companion object Key : PortKey<TranscribePort>("transcribe")
}
