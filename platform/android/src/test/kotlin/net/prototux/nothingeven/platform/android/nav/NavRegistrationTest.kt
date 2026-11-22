package net.prototux.nothingeven.platform.android.nav

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class NavRegistrationTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val unregistered = CopyOnWriteArrayList<Pair<String, Long>>()

    @AfterTest
    fun stop() = scope.cancel()

    @Test
    fun aRegistrationStillInItsBinderCallIsUnregisteredOnceItLands() = runBlocking {
        val inCall = CountDownLatch(1)
        val release = CountDownLatch(1)
        val r = NavRegistration<String>(scope, 10.milliseconds) {
            inCall.countDown()
            release.await(5, TimeUnit.SECONDS) // a blocking binder call
            42L
        }
        r.start("osmand")
        assertTrue(inCall.await(5, TimeUnit.SECONDS))
        // The flow ends while OsmAnd is still answering the registration.
        val finishing = Thread {
            runBlocking { r.finish { b, id -> unregistered += b to id } }
        }.apply { start() }
        Thread.sleep(50)
        assertTrue(unregistered.isEmpty(), "not unregistered before the registration landed")
        release.countDown()
        finishing.join(5_000)
        assertEquals(listOf("osmand" to 42L), unregistered.toList())
    }

    @Test
    fun aRefusedRegistrationIsRetriedAndNothingIsUnregisteredWhenItNeverSucceeded() = runBlocking {
        val calls = AtomicInteger()
        val r = NavRegistration<String>(scope, 10.milliseconds) { calls.incrementAndGet(); NavRegistration.NOT_REGISTERED }
        r.start("osmand")
        withTimeout(5.seconds) { while (calls.get() < 3) Thread.sleep(5) }
        r.finish { b, id -> unregistered += b to id }
        assertTrue(unregistered.isEmpty())
    }

    @Test
    fun aNewBinderRegistersAgainAfterTheServiceWasLost() = runBlocking {
        val ids = CopyOnWriteArrayList<String>()
        val r = NavRegistration<String>(scope, 10.milliseconds) { ids += it; ids.size.toLong() }
        r.start("first")
        withTimeout(5.seconds) { while (ids.size < 1) Thread.sleep(5) }
        r.lost()
        r.start("second")
        withTimeout(5.seconds) { while (ids.size < 2) Thread.sleep(5) }
        r.finish { b, id -> unregistered += b to id }
        assertEquals(listOf("second" to 2L), unregistered.toList())
    }
}
