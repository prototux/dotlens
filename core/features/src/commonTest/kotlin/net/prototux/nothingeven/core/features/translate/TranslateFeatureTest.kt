package net.prototux.nothingeven.core.features.translate

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.LanguagePair
import net.prototux.nothingeven.core.device.Port
import net.prototux.nothingeven.core.device.PortKey
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.TranslateLanguage
import net.prototux.nothingeven.core.device.TranslatePort
import net.prototux.nothingeven.core.device.TranslateRequest
import net.prototux.nothingeven.core.features.Harness
import net.prototux.nothingeven.core.features.evenai.FakeMic
import net.prototux.nothingeven.core.features.transcribe.FakeTranslatePort
import net.prototux.nothingeven.core.features.transcribe.FakeTranslator
import net.prototux.nothingeven.core.features.transcribe.ScriptedStt
import net.prototux.nothingeven.core.providers.settings.SettingValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class TranslateFeatureTest {
    private val port = FakeTranslatePort()
    private val stt = ScriptedStt("Bonjour à tous")
    private val translator = FakeTranslator()
    private val chosen = mutableListOf<TranslateBackend>()
    private val mic = FakeMic(endless = false)

    private fun TestScope.started(settings: Map<String, SettingValue> = emptyMap()): Pair<Harness, TranslateFeature> {
        val feature = TranslateFeature(
            TranslateDeps(audioIn = mic, stt = { stt }, translator = { chosen += it; translator }),
        )
        val h = Harness(this, mapOf<PortKey<*>, Port>(TranslatePort to port), feature)
        h.config[TranslateFeature.ID] = settings
        h.start()
        h.ready()
        return h to feature
    }

    private suspend fun TestScope.glasses(r: TranslateRequest) {
        port.requests.emit(r)
        runCurrent()
    }

    @Test
    fun aMenuOpenShowsTheGrowingLineThenItsTranslation() = runTest {
        val (_, feature) = started(mapOf("source_lang" to SettingValue.Text("fr"), "target_lang" to SettingValue.Text("en")))
        glasses(TranslateRequest.Opened)
        advanceTimeBy(5.seconds)

        val (pair, picker) = port.opens.single()
        assertEquals(LanguagePair("FR", "EN"), pair)
        assertEquals(TranslateLanguage("AUTO", "Auto"), picker.first())
        assertTrue(TranslateLanguage("FR", "French") in picker)
        assertEquals(
            listOf(Triple("Bonjour", TranslateFeature.PARTIAL, false), Triple("Bonjour à tous", "[en] Bonjour à tous", true)),
            port.results,
        )
        assertEquals(Triple("Bonjour à tous", "fr", "en"), translator.calls.single())
        assertEquals("fr", stt.options.first().language)
        assertEquals(listOf(TranslatedLine("Bonjour à tous", "[en] Bonjour à tous")), feature.lines.value)
        assertEquals(listOf(TranslateBackend.Llm), chosen)
    }

    @Test
    fun theProviderSettingPicksTheTranslatorAndAutoLetsTheServerDetect() = runTest {
        started(mapOf(TranslateConfigs.PROVIDER to SettingValue.Text("libretranslate")))
        glasses(TranslateRequest.Opened)
        advanceTimeBy(5.seconds)
        assertEquals(listOf(TranslateBackend.Libretranslate), chosen)
        assertEquals(LanguagePair("AUTO", "EN"), port.opens.single().first)
        assertEquals("", stt.options.first().language)
        assertEquals("auto", translator.calls.single().second)
    }

    @Test
    fun aLanguagePickedOnTheGlassesBecomesTheSourceUntilTheConfigChanges() = runTest {
        val (h, feature) = started()
        glasses(TranslateRequest.Opened)
        advanceTimeBy(5.seconds)
        glasses(TranslateRequest.LanguagePicked("DE"))
        assertEquals(LanguagePair("DE", "EN"), feature.pair.value)
        advanceTimeBy(5.seconds)
        assertEquals(2, mic.opened)
        assertEquals("de", stt.options.last().language)
        assertEquals("de", translator.calls.last().second)

        h.config[TranslateFeature.ID] = mapOf("target_lang" to SettingValue.Text("es"))
        runCurrent()
        glasses(TranslateRequest.Closed)
        glasses(TranslateRequest.Opened)
        assertEquals(LanguagePair("AUTO", "ES"), port.opens.last().first)
    }

    @Test
    fun pauseStopsListeningResumeStartsAgainCloseEnds() = runTest {
        val (_, feature) = started()
        glasses(TranslateRequest.Opened)
        glasses(TranslateRequest.Paused)
        advanceTimeBy(5.seconds)
        assertTrue(port.results.isEmpty())
        glasses(TranslateRequest.Resumed)
        advanceTimeBy(5.seconds)
        assertEquals(1, port.opens.size)
        assertEquals(1, port.results.count { it.third })
        glasses(TranslateRequest.Closed)
        assertNull(feature.pair.value)
        assertEquals(0, port.closes)
    }

    @Test
    fun thePhoneOpensAndClosesTheApp() = runTest {
        val feature = TranslateFeature()
        assertFalse(feature.start())
        val (_, f) = started()
        assertTrue(f.start())
        runCurrent()
        assertEquals(1, port.opens.size)
        assertTrue(f.stop())
        runCurrent()
        assertEquals(1, port.closes)
    }

    @Test
    fun aRefusedOpenListensToNothing() = runTest {
        port.openAnswer = PortResult.Rejected(66, "translate: error code 66")
        val (h, feature) = started()
        glasses(TranslateRequest.Opened)
        advanceTimeBy(5.seconds)
        assertEquals(0, mic.opened)
        assertNull(feature.pair.value)
        assertTrue(h.logs.any { "did not open Translate" in it })
    }

    @Test
    fun withoutSpeechToTextTheSessionSaysSoAndListensToNothing() = runTest {
        val feature = TranslateFeature(TranslateDeps(audioIn = mic, stt = { null }, translator = { translator }))
        val h = Harness(this, mapOf<PortKey<*>, Port>(TranslatePort to port), feature)
        h.start()
        h.ready()
        glasses(TranslateRequest.Opened)
        advanceTimeBy(5.seconds)
        assertTrue(h.logs.any { "no speech-to-text provider" in it })
        assertEquals(0, mic.opened)
    }

    @Test
    fun aFailedTranslationStillShowsWhatWasHeard() = runTest {
        translator.fail = true
        val (h, _) = started(mapOf(TranslateConfigs.SHOW_ORIGINAL to SettingValue.Flag(true)))
        glasses(TranslateRequest.Opened)
        advanceTimeBy(5.seconds)
        assertEquals(Triple("Bonjour à tous", "", true), port.results.last())
        assertTrue(h.logs.any { "translator down" in it })
    }
}
