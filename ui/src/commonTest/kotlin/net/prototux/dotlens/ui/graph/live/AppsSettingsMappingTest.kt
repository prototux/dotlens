package net.prototux.nothingeven.ui.graph.live

import net.prototux.nothingeven.core.data.config.AppConfig
import net.prototux.nothingeven.core.data.config.problems
import net.prototux.nothingeven.ui.model.AppsSettings
import net.prototux.nothingeven.ui.model.CalDavAccount
import net.prototux.nothingeven.ui.model.ConversateSettings
import net.prototux.nothingeven.ui.model.DecisionBackendId
import net.prototux.nothingeven.ui.model.NavSource
import net.prototux.nothingeven.ui.model.NavigateSettings
import net.prototux.nothingeven.ui.model.NotesBackendId
import net.prototux.nothingeven.ui.model.NotesSettings
import net.prototux.nothingeven.ui.model.QuickListBackendId
import net.prototux.nothingeven.ui.model.QuickListSettings
import net.prototux.nothingeven.ui.model.RouterId
import net.prototux.nothingeven.ui.model.TaskProviderApp
import net.prototux.nothingeven.ui.model.TelepromptMode
import net.prototux.nothingeven.ui.model.TelepromptSettings
import net.prototux.nothingeven.ui.model.TranscribeSettings
import net.prototux.nothingeven.ui.model.TranslateSettings
import net.prototux.nothingeven.ui.model.TravelProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AppsSettingsMappingTest {
    private val edited = AppsSettings(
        conversate = ConversateSettings(DecisionBackendId.Laya, insights = false, actionItemsToQuickList = false, cueSeconds = 15, maxCuesPerMinute = 3.0, minWords = 8),
        translate = TranslateSettings("fr", "de", showOriginal = false),
        transcribe = TranscribeSettings("nl", saveToNotes = true),
        teleprompt = TelepromptSettings(TelepromptMode.AiFollow, 180),
        navigate = NavigateSettings(NavSource.OsmAnd, RouterId.Valhalla, "http://valhalla.lan:8002", TravelProfile.Bike, "https://tiles.lan/{z}/{x}/{y}.png"),
        quickList = QuickListSettings(QuickListBackendId.CalDav, CalDavAccount("https://dav.lan/tasks/", "me"), TaskProviderApp.TasksOrg),
        notes = NotesSettings(NotesBackendId.MarkdownFolder, "/home/me/notes", CalDavAccount("https://dav.lan/journal/", "me")),
    )

    @Test
    fun theAppsSettingsSurviveARoundTripThroughTheConfig() {
        val config = AppConfig().withApps(edited)
        assertEquals(edited, config.appsSettings())
        assertEquals(emptyList(), config.problems(), "what the screens write validates")
    }

    @Test
    fun configNamesAreTheFeaturesOwn() {
        val c = AppConfig().withApps(edited)
        assertEquals("laya", c.conversate.decisionModel)
        assertEquals("ai", c.teleprompter.mode, "v1's name")
        assertEquals("osmand", c.navigation.app)
        assertEquals("bike", c.navigation.profile)
        assertEquals("tasks_org", c.quicklist.androidProvider)
        assertEquals("markdown_folder", c.notes.backend)
    }

    @Test
    fun keysTheScreensDoNotShowAreKept() {
        val before = AppConfig().let {
            it.copy(
                conversate = it.conversate.copy(refractoryS = 4.0, summaryPrompt = "short"),
                navigation = it.navigation.copy(gpsdHost = "10.0.0.2", favorites = listOf("Home=48.1,2.3")),
                quicklist = it.quicklist.copy(pollS = 120),
            )
        }
        val after = before.withApps(edited)
        assertEquals(4.0, after.conversate.refractoryS)
        assertEquals("short", after.conversate.summaryPrompt)
        assertEquals("10.0.0.2", after.navigation.gpsdHost)
        assertEquals(listOf("Home=48.1,2.3"), after.navigation.favorites)
        assertEquals(120, after.quicklist.pollS)
    }

    @Test
    fun theWholeSettingsMappingCarriesTheAppsAndTheirCleartextHosts() {
        val config = AppConfig().withApps(edited)
        val s = config.toSettings()
        assertEquals(edited, s.apps)
        assertEquals(edited, AppConfig().withSettings(s).appsSettings())
        assertTrue("valhalla.lan" in config.netSettings().cleartextHosts)
    }
}
