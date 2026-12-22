package net.prototux.dotlens.core.features.brief

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.dotlens.core.device.ForwardedInput
import net.prototux.dotlens.core.device.Port
import net.prototux.dotlens.core.device.PortKey
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.TextPort
import net.prototux.dotlens.core.features.Harness
import net.prototux.dotlens.core.features.conversate.FakeLlm
import net.prototux.dotlens.core.features.evenai.FakeMic
import net.prototux.dotlens.core.features.transcribe.FakeNotes
import net.prototux.dotlens.core.features.transcribe.ScriptedStt
import net.prototux.dotlens.core.providers.llm.ChatRequest
import net.prototux.dotlens.core.providers.settings.SettingValue

@OptIn(ExperimentalCoroutinesApi::class)
class BriefFeatureTest {
    private class FakeText : TextPort {
        val pages = mutableListOf<String>()
        var clears = 0
        var answer: PortResult = PortResult.Ok
        override suspend fun show(text: String): PortResult = answer.also { if (it == PortResult.Ok) pages += text }
        override suspend fun clear(): PortResult = PortResult.Ok.also { clears++ }
    }

    private val text = FakeText()
    private val notes = FakeNotes.saving()
    private var update: String? = """Sure: {"topic":"Budget","questions":["Can you cut 10%?"],"promises":["Ana sends figures"],"facts":["Friday 3 pm"]}"""
    private val llm = FakeLlm { r ->
        val system = r.messages.first().content.orEmpty()
        when {
            "running brief" in system -> update
            "say next" in system || "could say" in system -> "Yes, from March."
            else -> "They asked about the budget."
        }
    }

    private fun TestScope.connected(enabled: Boolean = true, save: Boolean = false): Pair<Harness, BriefFeature> {
        val deps = BriefDeps(FakeMic(endless = false), { ScriptedStt("Can you cut ten percent?") }, { llm }, notes)
        val feature = BriefFeature(deps)
        val h = Harness(this, mapOf<PortKey<*>, Port>(TextPort to text), feature)
        h.config[BriefFeature.ID] = mapOf("enabled" to SettingValue.Flag(enabled), BriefFeature.SAVE_TO_NOTES to SettingValue.Flag(save))
        h.start()
        h.ready()
        return h to feature
    }

    private suspend fun TestScope.input(h: Harness, e: ForwardedInput) {
        h.driver.events.emit(e)
        runCurrent()
    }

    private fun user(r: ChatRequest) = r.messages.last().content.orEmpty()

    @Test
    fun itIsOffUnlessTurnedOn() = runTest {
        val feature = BriefFeature()
        val h = Harness(this, mapOf<PortKey<*>, Port>(TextPort to text), feature)
        h.start()
        h.ready()
        assertFalse(feature.start())
        assertEquals(emptyList(), text.pages)
    }

    @Test
    fun theBriefReplacesTheListeningPageAndThenStaysStill() = runTest {
        val (_, feature) = connected()
        assertTrue(feature.start())
        advanceTimeBy(30.seconds)
        val page = "Budget\n? Can you cut 10%?\n! Ana sends figures\n- Friday 3 pm"
        assertEquals(listOf(BriefPage.LISTENING, page), text.pages.distinct())
        // Nobody speaks any more: no further calls and nothing redrawn.
        val calls = llm.requests.size
        val pages = text.pages.size
        advanceTimeBy(5.minutes)
        assertEquals(1, calls)
        assertEquals(calls, llm.requests.size)
        assertEquals(pages, text.pages.size)
        assertTrue("Can you cut ten percent?" in user(llm.requests.single()))
    }

    @Test
    fun aTapSuggestsAnAnswerAndTheBriefComesBack() = runTest {
        val (h, feature) = connected()
        feature.start()
        advanceTimeBy(30.seconds)
        val brief = text.pages.last()
        input(h, ForwardedInput.Click)
        assertEquals("Yes, from March.", text.pages.last())
        input(h, ForwardedInput.Click)
        assertEquals(brief, text.pages.last(), "a second tap returns to the brief")
        input(h, ForwardedInput.ScrollTop)
        assertEquals("They asked about the budget.", text.pages.last())
        advanceTimeBy(26.seconds)
        assertEquals(brief, text.pages.last(), "help goes away by itself")
    }

    @Test
    fun aFailedUpdateKeepsTheBriefAndIsRetriedWithTheSameWords() = runTest {
        update = null
        val (_, feature) = connected()
        feature.start()
        advanceTimeBy(30.seconds)
        assertEquals(BriefPage.LISTENING, text.pages.last())
        assertNotNull(feature.state.value.problem)
        update = """{"topic":"Budget"}"""
        advanceTimeBy(30.seconds)
        assertEquals("Budget", text.pages.last())
        assertNull(feature.state.value.problem)
        assertTrue("Can you cut ten percent?" in user(llm.requests.last()))
    }

    @Test
    fun aDoubleTapEndsTheTalkAndSavesItOnlyWhenAsked() = runTest {
        val (h, feature) = connected(save = true)
        feature.start()
        advanceTimeBy(30.seconds)
        input(h, ForwardedInput.DoubleClick)
        assertFalse(feature.state.value.running)
        assertEquals(1, text.clears)
        assertEquals(listOf("Talk 2026-11-22 08:00" to "Can you cut ten percent?"), notes.saved)
        assertTrue(feature.start(), "another talk can start")
        runCurrent()
        assertTrue(feature.state.value.running && feature.state.value.brief.isEmpty)
    }

    @Test
    fun nothingIsSavedByDefault() = runTest {
        val (_, feature) = connected()
        feature.start()
        advanceTimeBy(30.seconds)
        assertTrue(feature.stop())
        runCurrent()
        assertEquals(emptyList(), notes.saved)
    }

    @Test
    fun aLostLinkStillSavesTheTalk() = runTest {
        val (h, feature) = connected(save = true)
        feature.start()
        advanceTimeBy(30.seconds)
        h.reconnect()
        assertEquals(1, notes.saved.size)
        assertFalse(feature.state.value.running)
        assertNotNull(feature.state.value.problem)
    }

    @Test
    fun glassesThatRefuseThePageEndTheTalkWithAReason() = runTest {
        text.answer = PortResult.Rejected(null, "busy")
        val (_, feature) = connected()
        feature.start()
        runCurrent()
        assertFalse(feature.state.value.running)
        assertNotNull(feature.state.value.problem)
        assertEquals(0, llm.requests.size)
    }

    @Test
    fun aLongBriefKeepsFiveLinesWithSomethingOfEachKind() {
        val many = List(4) { "entry number $it that is much too long to fit on one line" }
        val lines = BriefPage.of(Brief("Topic", many, many, many)).lines()
        assertEquals(BriefPage.LINES, lines.size)
        assertEquals(listOf("T", "?", "?", "!", "-"), lines.map { it.take(1) })
        assertTrue(lines.all { it.length <= 40 })
    }

    @Test
    fun answersThatAreNoBriefAreRefusedAndOddFieldsIgnored() {
        assertNull(BriefWriter.parse("I cannot help with that."))
        assertEquals(Brief(facts = listOf("7")), BriefWriter.parse("""{"topic":null,"questions":"x","facts":[7,"",{}]}"""))
    }
}
