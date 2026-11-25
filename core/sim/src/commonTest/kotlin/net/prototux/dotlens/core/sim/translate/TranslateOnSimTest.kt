package net.prototux.nothingeven.core.sim.translate

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import net.prototux.nothingeven.core.device.LanguagePair
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.TranslateLanguage
import net.prototux.nothingeven.core.device.TranslatePort
import net.prototux.nothingeven.core.device.TranslateRequest
import net.prototux.nothingeven.core.sim.evenai.EvenAiRig.Companion.STEP
import net.prototux.nothingeven.core.sim.evenai.EvenAiRig.Companion.connected
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** The :device:g2 Translate port against the sim's hand-decoded Translate app. */
@OptIn(ExperimentalCoroutinesApi::class)
class TranslateOnSimTest {
    private val languages = listOf(TranslateLanguage("AUTO", "Auto"), TranslateLanguage("FR", "French"), TranslateLanguage("EN", "English"))

    @Test
    fun aMenuOpenGetsThePickerAndCaptionsInBothLanguages() = runTest {
        val r = connected()
        val port = assertNotNull(r.driver.port(TranslatePort))
        val opened = async { port.requests.first() }
        runCurrent()
        assertTrue(r.glasses.translate.open())
        assertEquals(TranslateRequest.Opened, withTimeout(STEP) { opened.await() })

        assertEquals(PortResult.Ok, port.open(LanguagePair("FR", "EN"), languages))
        assertEquals(PortResult.Ok, port.result("bonjour", "…", final = false))
        assertEquals("bonjour", r.glasses.translate.view.value.partial?.source)
        assertEquals(PortResult.Ok, port.result("bonjour à tous", "hello everyone", final = true))
        delay(10.seconds)

        val v = r.glasses.translate.view.value
        assertEquals(AppState.Open, v.state)
        assertEquals("FR>EN", v.pair)
        assertEquals("FR" to "EN", v.srcKey to v.dstKey)
        assertEquals(languages.map { it.key to it.name }, v.languages)
        assertEquals(listOf(TranslatedLine("bonjour à tous", "hello everyone", true)), v.lines)
        assertEquals(null, v.partial)
        assertTrue(v.heartbeats >= 2)
        assertEquals(emptyList(), v.problems)

        assertEquals(PortResult.Ok, port.close())
        assertEquals(AppState.Closed, r.glasses.translate.view.value.state)
    }

    @Test
    fun aStaleMagicIsRetriedUntilTheGlassesTakeTheOpen() = runTest {
        val r = connected()
        val port = assertNotNull(r.driver.port(TranslatePort))
        r.glasses.translate.refuseOpens(2)
        assertEquals(PortResult.Ok, port.open(LanguagePair("AUTO", "EN"), languages))
        assertEquals(1, r.glasses.translate.view.value.opens)
    }

    @Test
    fun aLanguagePickIsAnsweredAndReported() = runTest {
        val r = connected()
        val port = assertNotNull(r.driver.port(TranslatePort))
        port.open(LanguagePair("AUTO", "EN"), languages)
        val picked = async { port.requests.first() }
        runCurrent()
        r.glasses.translate.pickLanguage("FR")
        assertEquals(TranslateRequest.LanguagePicked("FR"), withTimeout(STEP) { picked.await() })
        delay(1.seconds)
        assertEquals(1, r.glasses.translate.view.value.languageAnswers)
    }
}
