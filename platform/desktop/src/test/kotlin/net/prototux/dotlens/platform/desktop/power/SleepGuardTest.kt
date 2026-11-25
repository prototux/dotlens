package net.prototux.nothingeven.platform.desktop.power

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class SleepGuardTest {
    private val events = mutableListOf<String>()
    private val inhibitor = SleepInhibitor { events += "lock"; AutoCloseable { events += "unlock" } }
    private val signals = Channel<Boolean>(Channel.UNLIMITED)

    @Test
    fun disconnectsBeforeTheLockGoesAndReconnectsAfterResume() = runTest {
        val guard = SleepGuard(inhibitor, signals.consumeAsFlow())
        val job = launch { guard.run(beforeSleep = { events += "disconnect" }, afterResume = { events += "reconnect" }) }
        runCurrent()
        assertEquals(listOf("lock"), events)

        signals.send(true)
        runCurrent()
        assertEquals(listOf("lock", "disconnect", "unlock"), events, "the machine may sleep only after the disconnect")

        signals.send(false)
        runCurrent()
        assertEquals(listOf("lock", "disconnect", "unlock", "lock", "reconnect"), events)

        job.cancel()
        runCurrent()
        assertEquals("unlock", events.last())
    }

    @Test
    fun aStuckDisconnectDoesNotHoldTheSuspendPastTheBudget() = runTest {
        val guard = SleepGuard(inhibitor, signals.consumeAsFlow(), budget = 3.seconds)
        val job = launch { guard.run(beforeSleep = { awaitCancellation() }, afterResume = {}) }
        signals.send(true)
        advanceTimeBy(2.seconds)
        runCurrent()
        assertEquals(listOf("lock"), events)
        advanceTimeBy(1.seconds + 1.seconds / 10)
        runCurrent()
        assertEquals(listOf("lock", "unlock"), events)
        job.cancel()
    }

    @Test
    fun withoutLogindTheGuardReturnsAndHoldsNothing() = runTest {
        val logged = CompletableDeferred<String>()
        val noBus = flow<Boolean> { throw InhibitException("system bus unavailable") }
        SleepGuard(inhibitor, noBus, log = { logged.complete(it) }).run(beforeSleep = {}, afterResume = {})
        assertEquals(listOf("lock", "unlock"), events)
        assertEquals(true, logged.await().contains("system bus unavailable"))
    }
}
