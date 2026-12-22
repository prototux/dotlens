package net.prototux.dotlens.core.net

import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import okhttp3.OkHttpClient
import okhttp3.Request

class ResponseLimitTest {
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { x ->
            if (x.requestURI.path == "/events") x.responseHeaders.add("Content-Type", "text/event-stream")
            val size = x.requestURI.query.toInt()
            x.sendResponseHeaders(200, 0) // chunked: the length is not announced
            x.responseBody.use { it.write(ByteArray(size)) }
        }
        start()
    }
    private val client = OkHttpClient.Builder().addInterceptor(ResponseLimit(maxBytes = 1000)).build()

    @AfterTest
    fun stop() = server.stop(0)

    private fun get(path: String) =
        client.newCall(Request.Builder().url("http://127.0.0.1:${server.address.port}$path").build()).execute().use { it.body.bytes().size }

    @Test
    fun aBodyPastTheLimitFailsAndOneWithinItDoesNot() {
        assertEquals(1000, get("/?1000"))
        assertFailsWith<IOException> { get("/?1001") }
    }

    @Test
    fun anEventStreamIsNotLimited() = assertEquals(5000, get("/events?5000"))
}
