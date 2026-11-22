package net.prototux.nothingeven.core.providers.assistant.lapin

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText

sealed interface LapinFrame {
    data class Text(val text: String) : LapinFrame

    class Binary(val bytes: ByteArray) : LapinFrame
}

/**
 * One WebSocket to a lapin server, reduced to what the protocol uses: text (JSON) and binary frames. The seam
 * lets the protocol tests run on virtual time; [KtorLapinConnector] is the only production implementation.
 */
interface LapinSocket {
    /** The next text or binary frame; null once the socket is closed. */
    suspend fun receive(): LapinFrame?

    suspend fun send(text: String)

    suspend fun send(bytes: ByteArray)

    suspend fun close()
}

fun interface LapinConnector {
    /** Opens [url] (`ws://` or `wss://`); throws when the server cannot be reached. */
    suspend fun open(url: String): LapinSocket
}

/** [http] must have the `WebSockets` plugin installed (the factory does). */
internal class KtorLapinConnector(private val http: HttpClient) : LapinConnector {
    override suspend fun open(url: String): LapinSocket = KtorLapinSocket(http.webSocketSession(url))
}

private class KtorLapinSocket(private val session: DefaultClientWebSocketSession) : LapinSocket {
    override suspend fun receive(): LapinFrame? {
        while (true) {
            // Ping, pong and close are handled by the session; a closed channel is the end.
            when (val frame = session.incoming.receiveCatching().getOrNull() ?: return null) {
                is Frame.Text -> return LapinFrame.Text(frame.readText())
                is Frame.Binary -> return LapinFrame.Binary(frame.data)
                else -> Unit
            }
        }
    }

    override suspend fun send(text: String) = session.send(Frame.Text(text))

    override suspend fun send(bytes: ByteArray) = session.send(Frame.Binary(true, bytes))

    override suspend fun close() = session.close()
}
