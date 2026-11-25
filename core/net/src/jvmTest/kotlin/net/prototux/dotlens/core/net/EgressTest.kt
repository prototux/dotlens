package net.prototux.nothingeven.core.net

import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.UnknownHostException
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import javax.net.SocketFactory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.OkHttpClient

/**
 * PLAN §2.4: with the Even cloud off, every listed host is refused before a DNS query or a socket.
 * The resolver below never resolves anything, so no test here reaches the network; the only sockets
 * are to the loopback server.
 */
class EgressTest {
    private val sockets = CountingSocketFactory()
    private val lookups: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val ptr = mutableMapOf("203.0.113.9" to "edge.cdn.evenreal.co")

    @Volatile
    private var settings = NetSettings()
    private val factory = OkHttpFactory(
        NetPolicy({ settings }, { ptr[it] }),
        OkHttpClient.Builder().socketFactory(sockets).build(),
        object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                lookups += hostname
                throw UnknownHostException("test resolver: $hostname")
            }
        },
    )
    private val features = listOf("weather", "firmware", "even_ai", "news").map(::FeatureId)
    private var server: HttpServer? = null

    @AfterTest
    fun stopServer() {
        server?.stop(0)
    }

    @Test
    fun everyEvenHostIsRefusedBeforeAnySocketWithTheSwitchOff() = runBlocking {
        val hosts = EvenCloud.knownHosts + EvenCloud.domainSuffixes +
            EvenCloud.domainSuffixes.map { "new-service.$it" } + "API.EvenRealities.COM"
        for (feature in features) factory.client(feature).use { client ->
            for (host in hosts) for (scheme in listOf("https", "http")) {
                val url = "$scheme://$host/v2/g/check_latest_firmware"
                assertEquals(Verdict.BlockedEvenCloud, client.refusal { get(url) }.verdict, url)
            }
        }
        assertNothingLeft()
    }

    @Test
    fun webSocketsAreRefusedToo() = runBlocking {
        factory.client(FeatureId("even_ai")) { install(WebSockets) }.use { client ->
            val refusal = client.refusal { webSocket("wss://api.evenrealities.com/ws") {} }
            assertEquals(Verdict.BlockedEvenCloud, refusal.verdict)
        }
        assertNothingLeft()
    }

    @Test
    fun theMasterSwitchNeedsTheFeatureToo() = runBlocking {
        settings = NetSettings(evenCloud = true, evenCloudFeatures = setOf(FeatureId("firmware")))
        factory.client(FeatureId("weather")).use { client ->
            assertEquals(Verdict.BlockedEvenCloud, client.refusal { get("https://api2.evenreal.co/") }.verdict)
        }
        assertNothingLeft()
        // Allowed: the request gets as far as the (refusing) test resolver, still without a socket.
        factory.client(FeatureId("firmware")).use { client ->
            val failure = client.failure { get("https://api2.evenreal.co/") }
            assertTrue(failure.causes().any { it is UnknownHostException }, "$failure")
        }
        assertEquals(setOf("api2.evenreal.co"), lookups.toSet())
        assertEquals(0, sockets.created.get())
    }

    @Test
    fun ipLiteralsReversingToEvenAreRefused() = runBlocking {
        factory.client(FeatureId("weather")).use { client ->
            assertEquals(Verdict.BlockedEvenCloud, client.refusal { get("https://203.0.113.9/") }.verdict)
        }
        assertNothingLeft()
    }

    @Test
    fun tailscaleIsNotBlocked() = runBlocking {
        factory.client(FeatureId("even_ai")).use { client ->
            val failure = client.failure { get("https://assistant.tail1234.ts.net/") }
            assertTrue(failure.causes().none { it is NetBlockedException }, "$failure")
        }
        assertEquals(setOf("assistant.tail1234.ts.net"), lookups.toSet())
    }

    @Test
    fun cleartextNeedsTheHostListed() = runBlocking {
        val base = startServer()
        factory.client(FeatureId("weather")).use { client ->
            assertEquals(Verdict.BlockedCleartext, client.refusal { get("$base/ok") }.verdict)
        }
        assertEquals(0, sockets.created.get())
        settings = NetSettings(cleartextHosts = setOf("127.0.0.1"))
        factory.client(FeatureId("weather")).use { client ->
            assertEquals("ok", client.get("$base/ok").bodyAsText())
        }
        assertTrue(sockets.created.get() > 0)
    }

    @Test
    fun redirectsToEvenAreRefusedAtTheHop() = runBlocking {
        val base = startServer()
        settings = NetSettings(cleartextHosts = setOf("127.0.0.1"))
        factory.client(FeatureId("news")).use { client ->
            assertEquals(Verdict.BlockedEvenCloud, client.refusal { get("$base/to-even") }.verdict)
            assertEquals(Verdict.BlockedEvenCloud, client.refusal { get("$base/to-even-ip") }.verdict)
        }
        assertEquals(emptyList(), lookups.toList())
    }

    @Test
    fun offlineKeepsLoopbackOnly() = runBlocking {
        val base = startServer()
        settings = NetSettings(offline = true, cleartextHosts = setOf("127.0.0.1"))
        factory.client(FeatureId("weather")).use { client ->
            assertEquals(Verdict.BlockedOffline, client.refusal { get("https://weather.example.org/") }.verdict)
            assertEquals("ok", client.get("$base/ok").bodyAsText())
        }
        assertEquals(emptyList(), lookups.toList())
    }

    @Test
    fun theDnsHookRefusesOnItsOwn() {
        val never = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = fail("resolved $hostname")
        }
        val dns = PolicyDns(NetPolicy({ NetSettings() }, { null }), FeatureId("weather"), never)
        val e = runCatching { dns.lookup("cdn.evenreal.co") }.exceptionOrNull()
        assertTrue(e is NetBlockedException && e.verdict == Verdict.BlockedEvenCloud, "$e")
    }

    private fun assertNothingLeft() {
        assertEquals(0, sockets.created.get(), "sockets opened")
        assertEquals(emptyList(), lookups.toList(), "DNS lookups")
    }

    /** A loopback server: `/ok`, and two redirects into Even's cloud (by name and by IP). */
    private fun startServer(): String {
        val s = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        s.createContext("/ok") { ex ->
            val body = "ok".toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        for ((path, target) in listOf("/to-even" to "http://cdn.evenreal.co/x", "/to-even-ip" to "http://203.0.113.9/x")) {
            s.createContext(path) { ex ->
                ex.responseHeaders.add("Location", target)
                ex.sendResponseHeaders(302, -1)
                ex.close()
            }
        }
        s.start()
        server = s
        return "http://127.0.0.1:${s.address.port}"
    }
}

private suspend fun HttpClient.failure(request: suspend HttpClient.() -> Unit): Throwable {
    try {
        request()
    } catch (e: Throwable) {
        return e
    }
    fail("the request went through")
}

private suspend fun HttpClient.refusal(request: suspend HttpClient.() -> Unit): NetBlockedException {
    val e = failure(request)
    return e.causes().filterIsInstance<NetBlockedException>().firstOrNull()
        ?: throw AssertionError("not refused by the policy", e)
}

private fun Throwable.causes(): Sequence<Throwable> =
    generateSequence(this) { it.cause } + suppressed.asSequence()

/** Counts every plain socket OkHttp creates; TLS sockets are layered on these. */
private class CountingSocketFactory : SocketFactory() {
    val created = AtomicInteger()
    private val system = getDefault()

    override fun createSocket(): Socket = count { system.createSocket() }
    override fun createSocket(host: String, port: Int): Socket = count { system.createSocket(host, port) }
    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
        count { system.createSocket(host, port, localHost, localPort) }
    override fun createSocket(host: InetAddress, port: Int): Socket = count { system.createSocket(host, port) }
    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
        count { system.createSocket(address, port, localAddress, localPort) }

    private fun count(make: () -> Socket): Socket {
        created.incrementAndGet()
        return make()
    }
}
