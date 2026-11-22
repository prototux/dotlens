package net.prototux.nothingeven.core.features.evenai

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.CardApp
import net.prototux.nothingeven.core.features.evenai.FakeMic.Companion.LOUD
import net.prototux.nothingeven.core.features.evenai.FakeMic.Companion.block
import net.prototux.nothingeven.core.features.evenai.backend.GateConfig
import net.prototux.nothingeven.core.features.evenai.backend.UtteranceGate
import net.prototux.nothingeven.core.features.evenai.backend.VoiceIntent
import net.prototux.nothingeven.core.features.evenai.backend.VoiceIntents
import net.prototux.nothingeven.core.features.evenai.backend.utterance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class PipelinePartsTest {
    private val quiet = block(0)
    private val loud = block(LOUD)

    @Test
    fun anUtteranceStartsWithItsPreRollAndEndsAfterTheSilence() = runTest {
        // 100 ms blocks: 5 quiet, 10 loud, then quiet; v1 defaults: 700 ms silence, 300 ms pre-roll.
        val mic = List(5) { quiet } + List(10) { loud } + List(20) { quiet }
        val out = flowOf(*mic.toTypedArray()).utterance().toList()
        assertEquals(3 + 10 + 7, out.size, "pre-roll, speech, the silence that ends it")
        assertEquals(loud, out[3])
    }

    @Test
    fun aBlipShorterThanTheMinimumIsNotAnUtterance() {
        val gate = UtteranceGate()
        val steps = (List(2) { loud } + List(8) { quiet } + List(5) { loud }).map(gate::feed)
        assertTrue(steps.take(10).all { it.pass.isEmpty() && !it.done }, "200 ms of speech is dropped")
        assertTrue(steps.drop(10).any { it.pass.isNotEmpty() }, "the next utterance gets through")
    }

    @Test
    fun nothingSaidEndsAtTheListenTimeout() {
        val gate = UtteranceGate(GateConfig(listenTimeout = 2.seconds))
        val steps = List(25) { quiet }.map(gate::feed)
        assertEquals(19, steps.indexOfFirst { it.done })
        assertTrue(steps.all { it.pass.isEmpty() })
    }

    @Test
    fun aPushToTalkReleaseFlushesWhatWasHeld() {
        val streaming = UtteranceGate()
        repeat(4) { streaming.feed(loud) }
        // 400 ms voiced: already streaming, so nothing is held back.
        assertTrue(streaming.end().isEmpty())
        // 200 ms voiced in 400 ms of speech: held (under the 350 ms voiced minimum), long enough to flush on release.
        val held = UtteranceGate()
        listOf(loud, loud, quiet, quiet).forEach { held.feed(it) }
        assertEquals(4, held.end().size)
    }

    @Test
    fun v1VoiceIntents() {
        assertEquals(VoiceIntent.Remember("buy milk"), VoiceIntents.match("Remember to buy milk"))
        assertEquals(VoiceIntent.Remember("eggs"), VoiceIntents.match("add eggs to my list."))
        assertEquals(VoiceIntent.Navigate("the station"), VoiceIntents.match("Navigate to the station"))
        assertEquals(VoiceIntent.Open(CardApp.Teleprompt), VoiceIntents.match("open the teleprompter"))
        assertEquals(VoiceIntent.Open(CardApp.QuickList), VoiceIntents.match("show my quick list"))
        assertEquals(VoiceIntent.Brightness(60, null), VoiceIntents.match("set brightness to 60%"))
        assertEquals(VoiceIntent.Brightness(null, true), VoiceIntents.match("a bit brighter please"))
        assertEquals(VoiceIntent.Brightness(null, false), VoiceIntents.match("make it darker"))
        assertNull(VoiceIntents.match("What time is it?"))
    }

    @Test
    fun localTimeFollowsTheOffset() {
        val local = LocalTime { 1.seconds * 3_600 }
        val at = Instant.parse("2026-02-28T23:30:00Z")
        assertEquals(LocalTime.Civil(2026, 3, 1, 0, 30), local.civil(at))
        assertEquals("2026-03-01 00:30", local.stamp(at))
        assertTrue(local.sameDay(at, Instant.parse("2026-03-01T10:00:00Z")))
    }
}
