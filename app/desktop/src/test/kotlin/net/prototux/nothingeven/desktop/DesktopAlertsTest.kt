package net.prototux.nothingeven.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.platform.desktop.ui.notify.DesktopNotification
import net.prototux.nothingeven.ui.graph.AiSessionSummary
import net.prototux.nothingeven.ui.graph.AiTurnEntry
import net.prototux.nothingeven.ui.graph.NoteConflict

class DesktopAlertsTest {
    private val t = Instant.parse("2026-11-22T10:00:00Z")
    private val sessions = MutableStateFlow(listOf(AiSessionSummary(1, t, "Old", turns = 2)))
    private val conflicts = MutableStateFlow(emptyList<NoteConflict>())
    private val turns = mutableMapOf(
        1L to listOf(AiTurnEntry(t, "old question", "old answer")),
        2L to listOf(AiTurnEntry(t, "What is the weather\nin Lyon?", "Sunny, 14 °C.")),
    )
    private val shown = mutableListOf<DesktopNotification>()
    private var looking = false

    private fun TestScope.started() {
        DesktopAlerts(sessions, { turns.getValue(it) }, conflicts, { looking }, shown::add).start(backgroundScope)
        runCurrent()
    }

    private fun conflict(id: String, title: String) = NoteConflict(id, title, "mine", "theirs", null, null)

    @Test
    fun aNewAnswerIsAnnouncedButNotTheHistoryAtStartUp() = runTest {
        started()
        assertEquals(emptyList(), shown)
        sessions.value = listOf(AiSessionSummary(2, t, "Weather", turns = 1)) + sessions.value
        runCurrent()
        assertEquals(DesktopNotification(DesktopAlerts.EVEN_AI, "Even AI: What is the weather in Lyon?", "Sunny, 14 °C."), shown.single())
    }

    @Test
    fun aFollowUpInTheSameSessionIsAnnouncedToo() = runTest {
        started()
        turns[1L] = turns.getValue(1L) + AiTurnEntry(t, "and tomorrow?", "Rain.")
        sessions.value = listOf(AiSessionSummary(1, t, "Old", turns = 3))
        runCurrent()
        assertEquals("Rain.", shown.single().body)
    }

    @Test
    fun nothingIsShownWhileTheUserIsLookingAtTheWindow() = runTest {
        started()
        looking = true
        sessions.value = listOf(AiSessionSummary(2, t, "Weather", turns = 1))
        conflicts.value = listOf(conflict("n1", "Groceries"))
        runCurrent()
        assertEquals(emptyList(), shown)
    }

    @Test
    fun onlyNewConflictsAreAnnouncedAndOneComingBackIsAnnouncedAgain() = runTest {
        conflicts.value = listOf(conflict("n0", "Existing"))
        started()
        conflicts.value = listOf(conflict("n0", "Existing"), conflict("n1", "Groceries"))
        runCurrent()
        assertEquals("Notes: “Groceries” changed in two places", shown.single().title)
        conflicts.value = emptyList()
        runCurrent()
        conflicts.value = listOf(conflict("n1", "Groceries"), conflict("n2", "Ideas"))
        runCurrent()
        assertEquals("Notes: 2 notes changed in two places", shown.last().title)
        assertEquals(2, shown.size)
    }
}
