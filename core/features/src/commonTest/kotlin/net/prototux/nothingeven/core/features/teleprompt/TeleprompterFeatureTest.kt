package net.prototux.nothingeven.core.features.teleprompt

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.Port
import net.prototux.nothingeven.core.device.PortKey
import net.prototux.nothingeven.core.device.TeleprompterMode
import net.prototux.nothingeven.core.device.TeleprompterPort
import net.prototux.nothingeven.core.device.TeleprompterRequest
import net.prototux.nothingeven.core.device.TeleprompterScript
import net.prototux.nothingeven.core.features.Harness
import net.prototux.nothingeven.core.features.evenai.FakeMic
import net.prototux.nothingeven.core.features.transcribe.FakeScripts
import net.prototux.nothingeven.core.features.transcribe.FakeTeleprompterPort
import net.prototux.nothingeven.core.features.transcribe.ScriptedStt
import net.prototux.nothingeven.core.providers.settings.SettingValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class TeleprompterFeatureTest {
    private val speech = "Good morning everyone. Today we talk about the glasses, and how they follow your voice."
    private val keynote = PromptScript(2, "Keynote", speech)
    private val toast = PromptScript(5, "Toast", "To the happy couple.")
    private val scripts = FakeScripts(keynote, toast)
    private val port = FakeTeleprompterPort()
    private var stt = ScriptedStt("good morning everyone today we talk")
    private val mic = FakeMic(endless = false)

    private fun TestScope.started(settings: Map<String, SettingValue> = emptyMap()): Pair<Harness, TeleprompterFeature> {
        val feature = TeleprompterFeature(TeleprompterDeps(scripts, audioIn = mic, stt = { stt }))
        val h = Harness(this, mapOf<PortKey<*>, Port>(TeleprompterPort to port), feature)
        h.config[TeleprompterFeature.ID] = settings
        h.start()
        h.ready()
        return h to feature
    }

    private suspend fun TestScope.glasses(r: TeleprompterRequest) {
        port.requests.emit(r)
        runCurrent()
    }

    @Test
    fun theGlassesListThePicksAndStartTheScriptWithTheSavedModeAndSpeed() = runTest {
        val (_, feature) = started(mapOf(TeleprompterFeature.MODE to SettingValue.Text("auto"), TeleprompterFeature.WPM to SettingValue.Integer(180)))
        glasses(TeleprompterRequest.ListScripts)
        assertEquals(listOf(TeleprompterScript("2", "Keynote"), TeleprompterScript("5", "Toast")) to TeleprompterMode.Auto, port.lists.single())

        glasses(TeleprompterRequest.Select("5"))
        val start = port.starts.single()
        assertEquals(toast.text, start.text)
        assertEquals(TeleprompterMode.Auto, start.mode)
        assertEquals(180, start.wordsPerMinute)
        assertEquals(3.seconds, start.countdown)
        assertEquals(toast, feature.showing.value)
        assertEquals(listOf(5L), scripts.used)
        // Auto mode: the glasses scroll, nobody listens.
        advanceTimeBy(5.seconds)
        assertEquals(0, mic.opened)
    }

    @Test
    fun aiFollowMovesTheGlassesToTheSpokenLine() = runTest {
        val (_, feature) = started()
        assertTrue(feature.start(2, TeleprompterMode.Ai))
        runCurrent()
        advanceTimeBy(5.seconds)
        assertEquals(TeleprompterMode.Ai, port.starts.single().mode)
        assertEquals(listOf(speech.indexOf("morning"), speech.indexOf("about")), port.follows)
    }

    @Test
    fun followingResumesWhereTheWearerScrolledAndAModeSwitchStartsOrStopsIt() = runTest {
        stt = ScriptedStt("the glasses and how")
        started()
        glasses(TeleprompterRequest.Select("2"))
        advanceTimeBy(5.seconds)
        assertEquals(0, mic.opened)

        glasses(TeleprompterRequest.Scrolled(speech.indexOf("the glasses")))
        glasses(TeleprompterRequest.ModeSwitched(TeleprompterMode.Ai))
        advanceTimeBy(5.seconds)
        assertEquals(listOf(speech.indexOf("glasses"), speech.indexOf("they")), port.follows)

        glasses(TeleprompterRequest.ModeSwitched(TeleprompterMode.Manual))
        advanceTimeBy(5.seconds)
        assertEquals(1, mic.opened)
        assertEquals(2, port.follows.size)
    }

    @Test
    fun thePhoneStartsAndStopsAndTheGlassesClose() = runTest {
        assertFalse(TeleprompterFeature(TeleprompterDeps(scripts)).start(2))
        val (h, feature) = started()
        assertTrue(feature.start(99))
        runCurrent()
        assertTrue(h.logs.any { "no script 99" in it })
        assertTrue(feature.start(2))
        runCurrent()
        assertEquals(keynote, feature.showing.value)
        assertTrue(feature.stop())
        runCurrent()
        assertEquals(1, port.stops)
        assertNull(feature.showing.value)

        glasses(TeleprompterRequest.Select("2"))
        glasses(TeleprompterRequest.Closed)
        assertNull(feature.showing.value)
        glasses(TeleprompterRequest.Select("not-a-number"))
        assertTrue(h.logs.any { "unknown script" in it })
    }
}
