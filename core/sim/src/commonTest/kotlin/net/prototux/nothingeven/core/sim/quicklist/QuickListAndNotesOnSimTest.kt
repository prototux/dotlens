package net.prototux.nothingeven.core.sim.quicklist

import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.notes.NoteListDirection
import net.prototux.nothingeven.core.device.notes.NotePort
import net.prototux.nothingeven.core.device.notes.NoteRequest
import net.prototux.nothingeven.core.device.notes.NoteSummary
import net.prototux.nothingeven.core.device.quicklist.QuickListEntry
import net.prototux.nothingeven.core.device.quicklist.QuickListPort
import net.prototux.nothingeven.core.device.quicklist.QuickListTick
import net.prototux.nothingeven.core.sim.evenai.EvenAiRig.Companion.STEP
import net.prototux.nothingeven.core.sim.evenai.EvenAiRig.Companion.connected
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The :device:g2 QuickList and note ports against the sim's hand-decoded models of SID 12 and SID 18. */
class QuickListAndNotesOnSimTest {
    @Test
    fun theListReachesTheGlassesAndATickComesBack() = runTest {
        val r = connected()
        val port = assertNotNull(r.driver.port(QuickListPort))
        val rows = listOf(QuickListEntry(11, "Milk", false), QuickListEntry(22, "Eggs ü", true))
        assertEquals(PortResult.Ok, port.show(rows))
        val v = r.glasses.quickList.view.value
        assertEquals(listOf(SimQuickRow(11, "Milk", false), SimQuickRow(22, "Eggs ü", true)), v.rows)
        assertTrue(v.problems.isEmpty(), "${v.problems}")

        val tick = async { port.ticks.first() }
        runCurrent()
        assertTrue(r.glasses.quickList.tick(11))
        assertEquals(QuickListTick(11, true), withTimeout(STEP) { tick.await() })

        assertTrue(r.glasses.quickList.scroll(22))
        withTimeout(STEP) { r.glasses.quickList.view.first { it.pageAnswers == 1 } }
        assertEquals(PortResult.Ok, port.show(emptyList()))
        assertEquals(emptyList(), r.glasses.quickList.view.value.rows)
    }

    @Test
    fun theNotesAppAsksAndThePortAnswersWithTheRequestId() = runTest {
        val r = connected()
        val port = assertNotNull(r.driver.port(NotePort))
        val asked = async { port.requests.first { it is NoteRequest.ListPage } as NoteRequest.ListPage }
        runCurrent()
        assertTrue(r.glasses.notes.open())
        val id = assertNotNull(r.glasses.notes.requestList())
        val req = withTimeout(STEP) { asked.await() }
        assertEquals(NoteRequest.ListPage(id, NoteListDirection.First, null), req)

        val notes = listOf(NoteSummary("ab", "Groceries", "milk", "09:00", pinned = true))
        assertEquals(PortResult.Ok, port.list(req.requestId, req.direction, req.from, notes, more = false))
        assertEquals(PortResult.Ok, port.draft(0, "Hello", 1, final = false))
        assertEquals(PortResult.Ok, port.draft(5, " world", 1, final = true))
        assertEquals(PortResult.Ok, port.refresh())
        val v = r.glasses.notes.view.value
        assertEquals(listOf("Groceries"), v.rows.map { it.title })
        assertEquals("Hello world", v.draft)
        assertTrue(v.draftFinal)
        assertEquals(1, v.refreshes)
        assertTrue(v.problems.isEmpty(), "${v.problems}")
    }
}
