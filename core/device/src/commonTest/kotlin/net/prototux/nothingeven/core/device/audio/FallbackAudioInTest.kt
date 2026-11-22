package net.prototux.nothingeven.core.device.audio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.test.runTest

class FallbackAudioInTest {
    private class FakeIn(override val name: String, private val source: () -> Flow<Pcm16k>) : AudioIn {
        var stopped = false

        override fun capture(): Flow<Pcm16k> = source().onCompletion { stopped = true }
    }

    private fun chunk(tag: Short) = Pcm16k(shortArrayOf(tag))

    private val phone = FakeIn("phone") { flow { repeat(3) { emit(chunk(9)) } } }

    @Test
    fun thePrimaryIsKeptWhenItSendsInTime() = runTest {
        val glasses = FakeIn("glasses") { flow { emit(chunk(1)); emit(chunk(2)) } }
        val reasons = mutableListOf<String>()
        val got = FallbackAudioIn(glasses, phone, 2.seconds) { reasons += it }.capture().toList()
        assertEquals(listOf<Short>(1, 2), got.map { it.samples[0] })
        assertTrue(reasons.isEmpty())
    }

    @Test
    fun aSilentPrimaryIsReplacedAfterTheGrace() = runTest {
        val glasses = FakeIn("glasses") { flow { awaitCancellation() } }
        val reasons = mutableListOf<String>()
        val got = FallbackAudioIn(glasses, phone, 2.seconds) { reasons += it }.capture().take(2).toList()
        assertEquals(listOf<Short>(9, 9), got.map { it.samples[0] })
        assertEquals(2_000, testScheduler.currentTime)
        assertEquals(listOf("no audio from glasses within 2s"), reasons)
        assertTrue(glasses.stopped)
    }

    @Test
    fun aPrimaryThatCannotOpenIsReplacedAtOnce() = runTest {
        val glasses = FakeIn("glasses") { flow { throw AudioException("link down") } }
        val reasons = mutableListOf<String>()
        val got = FallbackAudioIn(glasses, phone, 2.seconds) { reasons += it }.capture().toList()
        assertEquals(3, got.size)
        assertEquals(0, testScheduler.currentTime)
        assertEquals(listOf("glasses failed: link down"), reasons)
    }

    @Test
    fun aFailureAfterAudioFlowedReachesTheCaller() = runTest {
        val glasses = FakeIn("glasses") { flow { emit(chunk(1)); throw AudioException("lost") } }
        assertFailsWith<AudioException> { FallbackAudioIn(glasses, phone, 2.seconds).capture().toList() }
    }
}
