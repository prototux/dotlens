package net.prototux.nothingeven.core.features.transcribe

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.audio.Pcm16k
import net.prototux.nothingeven.core.features.evenai.FakeMic
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.stt.SttOptions
import net.prototux.nothingeven.core.providers.stt.SttProvider
import net.prototux.nothingeven.core.providers.stt.Transcript
import net.prototux.nothingeven.core.providers.stt.Utterance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class LiveCaptionsTest {
    @Test
    fun anUtteranceGivesAGrowingLineThenTheFinalOne() = runTest {
        val stt = ScriptedStt("What time is it?")
        val captions = LiveCaptions(stt).captions(FakeMic(endless = false).capture()).toList()
        // 1 s of speech: the 1.5 s interim falls in the trailing silence, before the 700 ms end of speech.
        assertEquals(listOf(Caption("What", final = false), Caption("What time is it?", final = true)), captions)
    }

    @Test
    fun utterancesFollowEachOtherOnOneStream() = runTest {
        val stt = ScriptedStt("first one", "second one")
        val mic = flow<Pcm16k> {
            repeat(2) { FakeMic(quiet = 2, voiced = 10, endless = false).capture().collect { emit(it) } }
        }
        val finals = LiveCaptions(stt, CaptionConfig(interim = null)).captions(mic).toList()
        assertEquals(listOf(Caption("first one", true), Caption("second one", true)), finals)
    }

    @Test
    fun aGrowingLineIsSkippedWhenANewerOneWaitsButAFinalNeverIs() = runTest {
        val slow = object : SttProvider {
            var calls = 0
            override suspend fun transcribe(utterance: Utterance, o: SttOptions): ProviderResult<Transcript> {
                calls++
                delay(1.seconds)
                return ProviderResult.Ok(Transcript(if (utterance.final) "all of it" else "part", utterance.final))
            }
        }
        val captions = LiveCaptions(slow, CaptionConfig(interim = 200.milliseconds)).captions(FakeMic(endless = false).capture()).toList()
        // About six growing lines were cut while the provider was busy; only the newest of each wait was sent.
        assertTrue(slow.calls < 5, "${slow.calls} uploads")
        assertEquals(Caption("all of it", final = true), captions.last())
    }

    @Test
    fun aFailingProviderSkipsTheLineAndIsLogged() = runTest {
        val logs = mutableListOf<String>()
        val stt = ScriptedStt("x").apply { fail = true }
        assertEquals(emptyList(), LiveCaptions(stt, log = { logs += it }).captions(FakeMic(endless = false).capture()).toList())
        assertTrue(logs.any { "stt down" in it })
    }

    @Test
    fun speechCutAtTheEndOfTheStreamIsStillFinal() = runTest {
        val stt = ScriptedStt("cut short")
        // The stream stops 100 ms into the silence, before the gate would call the utterance over.
        val mic = FakeMic(quiet = 1, voiced = 8, endless = false).capture().take(10)
        val captions = LiveCaptions(stt, CaptionConfig(interim = null)).captions(mic).toList()
        assertEquals(listOf(Caption("cut short", true)), captions)
    }
}
