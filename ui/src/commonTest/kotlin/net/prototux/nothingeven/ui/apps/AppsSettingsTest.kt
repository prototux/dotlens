package net.prototux.nothingeven.ui.apps

import net.prototux.nothingeven.ui.model.AppSettings
import net.prototux.nothingeven.ui.model.AppsSettings
import net.prototux.nothingeven.ui.model.CalDavAccount
import net.prototux.nothingeven.ui.model.ConversateSettings
import net.prototux.nothingeven.ui.model.NavigateSettings
import net.prototux.nothingeven.ui.model.NotesSettings
import net.prototux.nothingeven.ui.model.QuickListSettings
import net.prototux.nothingeven.ui.model.TelepromptMode
import net.prototux.nothingeven.ui.model.TileUrl
import net.prototux.nothingeven.ui.model.fromConfig
import net.prototux.nothingeven.ui.model.readingMinutes
import net.prototux.nothingeven.ui.model.userUrls
import net.prototux.nothingeven.ui.model.wordCount
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppsSettingsTest {
    @Test
    fun layaNeedsLoopbackOrAKey() {
        assertNull(ConversateSettings.layaExposure("", keyStored = false), "nothing set, nothing to warn about")
        assertNull(ConversateSettings.layaExposure("http://127.0.0.1:8000", keyStored = false))
        assertNull(ConversateSettings.layaExposure("http://localhost:8000/v1", keyStored = false))
        assertNull(ConversateSettings.layaExposure("http://[::1]:8000", keyStored = false))
        assertNull(ConversateSettings.layaExposure("http://gpu.lan:8000", keyStored = true))
        val warning = ConversateSettings.layaExposure("http://gpu.lan:8000", keyStored = false)
        assertNotNull(warning)
        assertTrue("gpu.lan" in warning, warning)
    }

    @Test
    fun tileTemplatesNeedTheirPlaceholdersAndPublicOsmTilesAreFlagged() {
        assertNull(TileUrl.problem(""))
        assertNull(TileUrl.problem("https://tiles.lan/{z}/{x}/{y}.png"))
        assertEquals("The tile URL needs {y}", TileUrl.problem("https://tiles.lan/{z}/{x}.png"))
        assertNotNull(TileUrl.problem("ftp://tiles.lan/{z}/{x}/{y}.png"))
        assertNotNull(TileUrl.policyWarning(""), "empty means OSM's public tiles")
        assertNotNull(TileUrl.policyWarning("https://tile.openstreetmap.org/{z}/{x}/{y}.png"))
        assertNull(TileUrl.policyWarning("https://tiles.lan/{z}/{x}/{y}.png"))
    }

    @Test
    fun aSafTreeUriIsShownByItsDocumentId() {
        assertEquals("primary:Notes/Work", NotesSettings(folder = "content://com.android.externalstorage.documents/tree/primary%3ANotes%2FWork").folderLabel)
        assertEquals("/home/me/notes", NotesSettings(folder = "/home/me/notes").folderLabel)
        assertEquals("", NotesSettings().folderLabel)
    }

    @Test
    fun readingTimeRoundsUp() {
        assertEquals(3, wordCount("  one two\nthree  "))
        assertEquals(0, readingMinutes(0, 140))
        assertEquals(1, readingMinutes(1, 140))
        assertEquals(2, readingMinutes(141, 140))
    }

    @Test
    fun configValuesAreStableNamesWithADefaultForUnknownOnes() {
        assertEquals(TelepromptMode.AiFollow, fromConfig("ai", TelepromptMode.Manual), "v1's name for the AI mode")
        assertEquals(TelepromptMode.Manual, fromConfig("scroll", TelepromptMode.Manual))
    }

    @Test
    fun theAppsUrlsJoinTheCleartextAllowList() {
        val s = AppSettings(
            apps = AppsSettings(
                navigate = NavigateSettings(routerUrl = "http://osrm.lan:5000"),
                quickList = QuickListSettings(account = CalDavAccount("http://dav.lan/tasks/", "me")),
            ),
        )
        assertTrue("http://osrm.lan:5000" in s.userUrls())
        assertTrue("http://dav.lan/tasks/" in s.userUrls())
    }
}
