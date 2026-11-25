package net.prototux.nothingeven.platform.android.ble

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class GattOpQueueTest {
    private val write = OpKey.Write(G2Chars.WRITE)
    private val timeout = 5.seconds

    @Test
    fun operationsStartOneAtATimeInSubmissionOrder() = runTest {
        val queue = GattOpQueue()
        val started = mutableListOf<String>()
        val ops = listOf("discover" to OpKey.Discover, "mtu" to OpKey.Mtu, "write" to write).map { (name, key) ->
            async(start = CoroutineStart.UNDISPATCHED) {
                queue.run(key, timeout) { started += name; GattCodes.STARTED }
            }
        }
        runCurrent()
        assertEquals(listOf("discover"), started)

        assertFalse(queue.complete(OpKey.Mtu, 0), "a callback for another operation does not finish this one")
        assertTrue(queue.complete(OpKey.Discover, 0))
        runCurrent()
        assertEquals(listOf("discover", "mtu"), started)
        assertTrue(queue.complete(OpKey.Mtu, 0))
        runCurrent()
        assertTrue(queue.complete(write, 3))
        assertEquals(listOf(OpOutcome.Done(0), OpOutcome.Done(0), OpOutcome.Done(3)), ops.map { it.await() })
    }

    @Test
    fun aCallbackBeforeTheStartCallReturnsIsNotLost() = runTest {
        val queue = GattOpQueue()
        val r = queue.run(write, timeout) {
            queue.complete(write, 0) // Binder thread winning the race against start()'s return.
            GattCodes.STARTED
        }
        assertEquals(OpOutcome.Done(0), r)
    }

    @Test
    fun aRefusedStartDoesNotWait() = runTest {
        val queue = GattOpQueue()
        assertEquals(OpOutcome.NotStarted(GattCodes.ERROR_GATT_WRITE_REQUEST_BUSY), queue.run(write, timeout) { 201 })
        assertEquals(0L, currentTime)
    }

    @Test
    fun aMissingCallbackTimesOutAndFreesTheQueue() = runTest {
        val queue = GattOpQueue()
        assertEquals(OpOutcome.TimedOut, queue.run(write, timeout) { GattCodes.STARTED })
        assertEquals(5_000L, currentTime)
        assertFalse(queue.complete(write, 0), "the late callback finds nothing pending")
        val next = async(start = CoroutineStart.UNDISPATCHED) { queue.run(OpKey.Mtu, timeout) { GattCodes.STARTED } }
        queue.complete(OpKey.Mtu, 0)
        assertEquals(OpOutcome.Done(0), next.await())
    }

    @Test
    fun abortEndsTheRunningAndTheQueuedOperations() = runTest {
        val queue = GattOpQueue()
        var starts = 0
        val ops = List(3) {
            async(start = CoroutineStart.UNDISPATCHED) { queue.run(write, timeout) { starts++; GattCodes.STARTED } }
        }
        runCurrent()
        queue.abortAll()
        assertEquals(List(3) { OpOutcome.Aborted }, ops.map { it.await() })
        assertEquals(1, starts, "queued operations never reach a dead client")

        val after = async(start = CoroutineStart.UNDISPATCHED) { queue.run(write, timeout) { GattCodes.STARTED } }
        queue.complete(write, 0)
        assertEquals(OpOutcome.Done(0), after.await(), "the queue works again for the next client")
    }
}
