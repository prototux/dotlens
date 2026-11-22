package net.prototux.nothingeven.platform.desktop.ui.files

import java.nio.file.Path
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class PortalFilePickerTest {
    /** Answers every request with [next]; records what was asked and whether it was released. */
    private class FakePortal(var version: Int = 4) : PortalBus {
        val asked = mutableListOf<Triple<PortalMethod, String, PortalOptions>>()
        var next: PortalResponse? = PortalResponse(0, emptyList())
        var closedRequests = 0
        var withdrawn = 0

        override fun version() = version

        override fun start(method: PortalMethod, title: String, options: PortalOptions): PendingRequest {
            asked += Triple(method, title, options)
            val answer = CompletableDeferred<PortalResponse>()
            next?.let { answer.complete(it) }
            return object : PendingRequest {
                override val response: Deferred<PortalResponse> = answer

                override fun close() {
                    closedRequests++
                    if (!answer.isCompleted) withdrawn++
                }
            }
        }

        override fun close() = Unit
    }

    private val zip = FileFilter("NothingEven config", listOf("zip"))

    @Test
    fun aChosenFileComesBackAsAPathAndTheRequestIsReleased() = runTest {
        val portal = FakePortal().apply { next = PortalResponse(0, listOf("file:///home/me/My%20config.zip")) }
        val picked = PortalFilePicker(portal).openFiles("Import", zip)
        assertEquals(listOf(Path.of("/home/me/My config.zip")), picked)
        assertEquals(PortalOptions(filters = listOf(zip)), portal.asked.single().third)
        assertEquals(1, portal.closedRequests)
    }

    @Test
    fun aCancelIsAnEmptyAnswerNotAFailure() = runTest {
        val portal = FakePortal().apply { next = PortalResponse(1, emptyList()) }
        assertNull(PortalFilePicker(portal).saveFile("Export", "nothingeven.zip", zip))
        assertEquals(PortalOptions(currentName = "nothingeven.zip", filters = listOf(zip)), portal.asked.single().third)
    }

    @Test
    fun anyOtherResponseCodeFails() = runTest {
        val portal = FakePortal().apply { next = PortalResponse(2, emptyList()) }
        assertFailsWith<FilePickerException> { PortalFilePicker(portal).openFiles("Import") }
    }

    @Test
    fun foldersNeedFileChooserVersion3() = runTest {
        assertFailsWith<FilePickerException> { PortalFilePicker(FakePortal(version = 2)).pickFolder("Notes folder") }
        val portal = FakePortal().apply { next = PortalResponse(0, listOf("file:///home/me/notes")) }
        assertEquals(Path.of("/home/me/notes"), PortalFilePicker(portal).pickFolder("Notes folder"))
        assertTrue(portal.asked.single().third.directory)
    }

    @Test
    fun cancellingTheCallerWithdrawsTheDialog() = runTest {
        val portal = FakePortal().apply { next = null }
        val job = launch { PortalFilePicker(portal, io = EmptyCoroutineContext).openFiles("Import") }
        runCurrent()
        job.cancel()
        job.join()
        assertEquals(1, portal.withdrawn)
    }

    @Test
    fun onlyLocalFileUrisAreAccepted() {
        assertEquals(Path.of("/tmp/a b"), PortalFilePicker.pathOf("file:///tmp/a%20b"))
        assertFailsWith<FilePickerException> { PortalFilePicker.pathOf("https://example.org/x.zip") }
        assertFailsWith<FilePickerException> { PortalFilePicker.pathOf("file://server/share/x.zip") }
        assertFailsWith<FilePickerException> { PortalFilePicker.pathOf("not a uri") }
    }

    @Test
    fun theRequestPathFollowsThePortalRule() {
        assertEquals(
            "/org/freedesktop/portal/desktop/request/1_42/nothingeven7",
            DbusPortalBus.requestPath(":1.42", "nothingeven7"),
        )
    }

    @Test
    fun filtersMatchExtensionsIgnoringCase() {
        assertTrue(zip.accepts("Backup.ZIP"))
        assertEquals(listOf("*.zip"), zip.globs)
        assertEquals(false, zip.accepts("config.toml"))
    }
}
