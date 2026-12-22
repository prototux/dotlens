package net.prototux.dotlens.ui

import net.prototux.dotlens.ui.graph.live.withSettings
import net.prototux.dotlens.ui.graph.live.toSettings
import net.prototux.dotlens.core.data.config.AppConfig
import net.prototux.dotlens.ui.model.AppSettings
import net.prototux.dotlens.ui.model.EndpointUrl
import net.prototux.dotlens.ui.model.Feature
import net.prototux.dotlens.ui.model.ThemeId
import net.prototux.dotlens.ui.model.WidgetKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppSettingsTest {
    @Test
    fun evenCloudIsOffByDefaultForEveryFeature() {
        val s = AppSettings()
        assertFalse(s.evenCloud)
        assertEquals(ThemeId.Nothing, s.theme)
        assertFalse(s.firstRunDone)
        assertTrue(Feature.entries.none { s.mayUseEvenCloud(it) })
        assertTrue(WidgetKind.entries.none { w -> w.provider(s.dashboard.widget(w).provider)?.evenCloud == true })
    }

    @Test
    fun evenCloudNeedsTheMasterSwitchAndTheFeatureToggle() {
        val featureOnly = AppSettings().withFeature(Feature.EvenAi) { it.copy(evenCloud = true) }
        assertFalse(featureOnly.mayUseEvenCloud(Feature.EvenAi))
        val both = featureOnly.withEvenCloud(true)
        assertTrue(both.mayUseEvenCloud(Feature.EvenAi))
        assertFalse(both.mayUseEvenCloud(Feature.Translate))
        assertFalse(both.withEvenCloud(false).mayUseEvenCloud(Feature.EvenAi))
        assertTrue(both.withEvenCloud(false).feature(Feature.EvenAi).evenCloud, "toggle kept for later")
    }

    @Test
    fun aFeatureEvenCloudCannotServeNeverGetsIt() {
        val s = AppSettings().withEvenCloud(true).withFeature(Feature.Navigate) { it.copy(evenCloud = true) }
        assertFalse(s.mayUseEvenCloud(Feature.Navigate))
    }

    @Test
    fun turningEvenCloudOffMovesWidgetsToALocalProvider() {
        val on = AppSettings().withEvenCloud(true).withFeature(Feature.Dashboard) { it.copy(evenCloud = true) }
        val withCloudNews = on.copy(dashboard = on.dashboard.update(WidgetKind.News) { it.copy(provider = "even") })

        assertEquals("rss", withCloudNews.withEvenCloud(false).dashboard.widget(WidgetKind.News).provider)
        val dashboardToggleOff = withCloudNews.withFeature(Feature.Dashboard) { it.copy(evenCloud = false) }
        assertEquals("rss", dashboardToggleOff.dashboard.widget(WidgetKind.News).provider)
    }

    @Test
    fun endpointUrlChecks() {
        assertNull(EndpointUrl.problem("http://llm.lan:8080/v1"))
        assertNull(EndpointUrl.problem("wss://user@host.ts.net/ws"))
        assertNotNull(EndpointUrl.problem(""))
        assertNotNull(EndpointUrl.problem("llm.lan:8080"))
        assertNotNull(EndpointUrl.problem("https://"))
        assertNotNull(EndpointUrl.problem("https://:8080/x"))
        assertNotNull(EndpointUrl.problem("https://host/a b"))
    }

    @Test
    fun everyEvenCloudToggleSaysWhatTheFeatureWouldSend() {
        Feature.entries.forEach { f -> assertEquals(f.evenCloudCapable, f.cloudUse != null, f.label) }
    }

    @Test
    fun theLiveBriefIsOffByDefaultAndItsSwitchLivesInItsOwnSection() {
        val fresh = AppConfig()
        assertFalse(fresh.toSettings().feature(Feature.Brief).enabled)
        assertFalse(AppSettings().feature(Feature.Brief).enabled)
        val on = fresh.withSettings(fresh.toSettings().withFeature(Feature.Brief) { it.copy(enabled = true) })
        assertTrue(on.brief.enabled)
        assertEquals(fresh.features, on.features)
        assertTrue(on.toSettings().feature(Feature.Brief).enabled)
    }
}
