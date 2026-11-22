package net.prototux.nothingeven.core.providers.assistant.lapin

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.request.HttpResponseData
import io.ktor.http.Headers
import io.ktor.http.HttpProtocolVersion
import io.ktor.http.HttpStatusCode
import io.ktor.util.date.GMTDate
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketExtension
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.readText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * The Ktor adapter on MockEngine, which declares WebSocket support: the handler answers 101 with the server end
 * of a pair of frame channels as the body, which is what the WebSockets plugin expects from an engine.
 */
class KtorLapinSocketTest {
    private class ServerEnd(
        override val incoming: ReceiveChannel<Frame>,
        override val outgoing: SendChannel<Frame>,
        override val coroutineContext: CoroutineContext,
    ) : WebSocketSession {
        override var masking = false
        override var maxFrameSize = Long.MAX_VALUE
        override val extensions: List<WebSocketExtension<*>> = emptyList()
        override suspend fun flush() = Unit

        @Deprecated("Use cancel() instead.", level = DeprecationLevel.ERROR)
        override fun terminate() = Unit
    }

    @Test
    fun textAndBinaryFramesCrossAndACloseEndsReceive() = runTest {
        val toClient = Channel<Frame>(Channel.UNLIMITED)
        val fromClient = Channel<Frame>(Channel.UNLIMITED)
        var path = ""
        val engine = MockEngine { request ->
            path = request.url.toString()
            HttpResponseData(
                HttpStatusCode.SwitchingProtocols, GMTDate(), Headers.Empty, HttpProtocolVersion.HTTP_1_1,
                ServerEnd(toClient, fromClient, Job()), currentCoroutineContext(),
            )
        }
        val client = HttpClient(engine) { install(WebSockets) }
        // Ktor's client runs on real dispatchers: a virtual-time timeout would fire while it is still connecting.
        withContext(Dispatchers.Default.limitedParallelism(1)) { withTimeout(10.seconds) {
            val socket = KtorLapinConnector(client).open("ws://lapin.lan:8765/v1/device")
            assertTrue(path.endsWith("lapin.lan:8765/v1/device"), path)

            socket.send("""{"type":"hello"}""")
            assertEquals("""{"type":"hello"}""", assertIs<Frame.Text>(fromClient.receive()).readText())
            socket.send(byteArrayOf(1, 2, 3))
            assertContentEquals(byteArrayOf(1, 2, 3), assertIs<Frame.Binary>(fromClient.receive()).data)

            toClient.send(Frame.Text("""{"type":"welcome"}"""))
            assertEquals(LapinFrame.Text("""{"type":"welcome"}"""), socket.receive())
            toClient.send(Frame.Binary(true, byteArrayOf(2, 0, 0, 0, 0, 7)))
            assertContentEquals(byteArrayOf(2, 0, 0, 0, 0, 7), assertIs<LapinFrame.Binary>(socket.receive()).bytes)

            toClient.close()
            assertNull(socket.receive())
        } }
        client.close()
    }
}
