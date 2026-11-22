package net.prototux.nothingeven.ui.apps

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.ui.FakeGraph
import net.prototux.nothingeven.ui.apps.notes.NotesModel
import net.prototux.nothingeven.ui.apps.quicklist.QuickListModel
import net.prototux.nothingeven.ui.graph.AppSecret
import net.prototux.nothingeven.ui.graph.ConflictChoice
import net.prototux.nothingeven.ui.graph.Loaded
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.model.NotesBackendId
import net.prototux.nothingeven.ui.model.QuickListBackendId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class StoreModelsTest {
    @Test
    fun aBackEndThisDeviceCannotRunIsRefused() = runTest {
        val graph = FakeGraph()
        val model = QuickListModel(graph, backgroundScope)
        model.setBackend(QuickListBackendId.AndroidTasks)
        runCurrent()
        assertEquals(QuickListBackendId.Local, graph.settings.settings.value.apps.quickList.backend)
        assertTrue(model.state.value.actions.last?.outcome is Outcome.Failed)

        model.setBackend(QuickListBackendId.CalDav)
        runCurrent()
        assertEquals(QuickListBackendId.CalDav, graph.settings.settings.value.apps.quickList.backend)
    }

    @Test
    fun theCalDavAccountKeepsItsPasswordOutOfTheSettings() = runTest {
        val graph = FakeGraph()
        val model = QuickListModel(graph, backgroundScope)
        model.account.test()
        runCurrent()
        assertEquals(Outcome.Failed("Enter the CalDAV URL first"), model.state.value.actions.last?.outcome)

        model.account.setUrl("dav.lan/tasks")
        runCurrent()
        assertEquals("", graph.settings.settings.value.apps.quickList.account.url, "not an http(s) URL")

        model.account.setUrl(" https://dav.lan/tasks/ ")
        model.account.setUsername(" me ")
        model.account.savePassword("hunter2")
        runCurrent()
        val account = graph.settings.settings.value.apps.quickList.account
        assertEquals("https://dav.lan/tasks/", account.url)
        assertEquals("me", account.username)
        assertEquals(listOf<Pair<AppSecret, String?>>(AppSecret.QuickListPassword to "hunter2"), graph.apps.secrets.writes)
        assertTrue(model.state.value.caldav.passwordStored)
        assertFalse("hunter2" in graph.settings.settings.value.toString(), "the password is never a setting")

        model.account.test()
        runCurrent()
        assertEquals("test https://dav.lan/tasks/ null", graph.apps.quickList.calls.last(), "tested with the stored password")
        assertEquals(Outcome.Ok("12 tasks"), model.state.value.caldav.test)
    }

    @Test
    fun itemsAreTrimmedAndBlankOnesRefused() = runTest {
        val graph = FakeGraph()
        val model = QuickListModel(graph, backgroundScope)
        model.add("   ")
        model.add(" milk ")
        model.setDone("1", true)
        runCurrent()
        assertEquals(listOf("add milk", "done 1 true"), graph.apps.quickList.calls)
    }

    @Test
    fun aMarkdownFolderWithoutAFolderOpensThePickerAndSavesThePick() = runTest {
        val graph = FakeGraph()
        val model = NotesModel(graph, backgroundScope)
        model.setBackend(NotesBackendId.MarkdownFolder)
        runCurrent()
        val notes = graph.settings.settings.value.apps.notes
        assertEquals(NotesBackendId.MarkdownFolder, notes.backend)
        assertEquals(listOf("pick"), graph.apps.notes.calls)
        assertEquals("primary:Notes", notes.folderLabel)

        graph.apps.notes.pick = Loaded.Failed(Outcome.Failed("Cancelled"))
        model.pickFolder()
        runCurrent()
        assertEquals(notes.folder, graph.settings.settings.value.apps.notes.folder, "a cancelled pick keeps the folder")

        model.setBackend(NotesBackendId.CalDavJournal)
        runCurrent()
        assertEquals(NotesBackendId.MarkdownFolder, graph.settings.settings.value.apps.notes.backend, "not offered by this device")
    }

    @Test
    fun aConflictIsSettledByTheUsersChoice() = runTest {
        val graph = FakeGraph()
        val model = NotesModel(graph, backgroundScope)
        model.resolve("n1", ConflictChoice.KeepBoth)
        runCurrent()
        assertEquals(listOf("resolve n1 KeepBoth"), graph.apps.notes.calls)
    }
}
