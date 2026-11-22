package net.prototux.nothingeven.core.features.terminal

import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.terminal.TerminalContentKind
import net.prototux.nothingeven.core.device.terminal.TerminalSessionState
import net.prototux.nothingeven.core.device.terminal.TerminalUpdate
import net.prototux.nothingeven.core.providers.terminal.AgentQuestion
import net.prototux.nothingeven.core.providers.terminal.AgentState
import net.prototux.nothingeven.core.providers.terminal.PermissionOption
import net.prototux.nothingeven.core.providers.terminal.Phase
import net.prototux.nothingeven.core.providers.terminal.TerminalEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TerminalMapperTest {
    private val s = 7

    private fun mapper() = TerminalMapper(s, QueryIds())

    @Test
    fun aStreamedAnswerIsOneItemBetweenBeginAndEnd() {
        val m = mapper()
        val out = listOf(
            TerminalEvent.UserPrompt("fix the build"),
            TerminalEvent.Status(Phase.Busy),
            TerminalEvent.Status(Phase.ThinkStart),
            TerminalEvent.Status(Phase.TextStart),
            TerminalEvent.TextDelta("All "),
            TerminalEvent.TextDelta("green."),
            TerminalEvent.Status(Phase.TextEnd),
            TerminalEvent.Result(success = true, text = "All green."),
            TerminalEvent.Status(Phase.Idle),
        ).flatMap(m::map)
        assertEquals(
            listOf(
                TerminalUpdate.Upsert(s, 1, TerminalContentKind.UserInput, "fix the build"),
                TerminalUpdate.State(s, TerminalSessionState.Thinking),
                TerminalUpdate.State(s, TerminalSessionState.Thinking),
                TerminalUpdate.ThinkingWord(s, TerminalMapper.THINKING_WORDS[0]),
                TerminalUpdate.State(s, TerminalSessionState.Responding),
                TerminalUpdate.Sync(s, begin = true),
                TerminalUpdate.Upsert(s, 2, TerminalContentKind.AgentResult, "All "),
                TerminalUpdate.Upsert(s, 2, TerminalContentKind.AgentResult, "All green."),
                TerminalUpdate.Sync(s, begin = false),
                // The result repeats the streamed text: not shown twice.
                TerminalUpdate.State(s, TerminalSessionState.Idle),
                TerminalUpdate.State(s, TerminalSessionState.Idle),
            ),
            out,
        )
    }

    @Test
    fun aResultNothingStreamedAndAFailureAreShown() {
        val m = mapper()
        val quiet = m.map(TerminalEvent.Result(success = true, text = "Done"))
        assertTrue(TerminalUpdate.Upsert(s, 1, TerminalContentKind.AgentResult, "Done") in quiet)
        val failed = m.map(TerminalEvent.Result(success = false, text = "Interrupted by user"))
        assertTrue(failed.any { it is TerminalUpdate.Upsert && it.text == "Interrupted by user" })
        assertEquals(TerminalUpdate.State(s, TerminalSessionState.Idle), failed.last())
    }

    @Test
    fun longTextIsSplitIntoItemsThatFitWithoutBreakingCharacters() {
        val m = mapper()
        val text = "é".repeat(TerminalMapper.MAX_CONTENT_BYTES) // 2 bytes each: two full items
        val ups = m.map(TerminalEvent.TextDelta(text)).filterIsInstance<TerminalUpdate.Upsert>()
        val last = ups.groupBy { it.content }.mapValues { it.value.last().text }
        assertEquals(2, last.size)
        last.values.forEach { assertEquals(TerminalMapper.MAX_CONTENT_BYTES, it.encodeToByteArray().size) }
        assertEquals(text, last.values.joinToString(""))
    }

    @Test
    fun toolCallsAreOneItemEachUpdatedWhenTheyEnd() {
        val m = mapper()
        val start = m.map(TerminalEvent.ToolStart("Bash", "t1"))
        assertEquals(TerminalUpdate.State(s, TerminalSessionState.Tool), start[0])
        assertEquals(TerminalUpdate.Upsert(s, 1, TerminalContentKind.ToolActivity, "Bash…"), start[1])
        assertEquals(
            listOf(TerminalUpdate.Upsert(s, 1, TerminalContentKind.ToolActivity, "Ran ls")),
            m.map(TerminalEvent.ToolEnd("Bash", "t1", "Ran ls")),
        )
    }

    @Test
    fun aPermissionRequestIsAQueryWhoseOptionsMapBackToTheServersKeys() {
        val m = mapper()
        val out = m.map(
            TerminalEvent.PermissionRequest(
                "Bash", "rm -rf build", "", "tu1",
                listOf(PermissionOption("Allow", "allow"), PermissionOption("Always", "allowAlways"), PermissionOption("Deny", "deny")),
            ),
        )
        val q = assertIs<TerminalUpdate.Query>(out.last())
        assertEquals("Bash: rm -rf build", q.question)
        assertEquals(listOf("Allow", "Always", "Deny"), q.options)
        assertTrue(TerminalUpdate.State(s, TerminalSessionState.AwaitUser) in out)
        assertTrue(out.any { it is TerminalUpdate.Upsert && it.kind == TerminalContentKind.Query })
        assertNull(m.reply(q.query, 7), "no such option")
        assertEquals(QueryAnswer.Permission("allowAlways", "tu1"), m.reply(q.query, 1))
        // Not sent yet (the server refused or was unreachable): the wearer can pick again.
        assertEquals(QueryAnswer.Permission("deny", "tu1"), m.reply(q.query, 2))
        m.accepted(q.query)
        // Answered once only.
        assertNull(m.reply(q.query, 1))
        val answer = m.map(TerminalEvent.PermissionResult("Bash", "rm", "always")).single()
        assertEquals(TerminalUpdate.Upsert(s, 2, TerminalContentKind.Answer, "Bash: always allowed"), answer)
    }

    @Test
    fun anExpiredRequestIsShownAsSuch() {
        val m = mapper()
        m.map(TerminalEvent.PermissionRequest("Bash", "make", "", "tu1", listOf(PermissionOption("Allow", "allow"))))
        val q = m.map(TerminalEvent.PermissionRequest("Edit", "a.kt", "", "", listOf(PermissionOption("Allow", "allow")))).filterIsInstance<TerminalUpdate.Query>().single()
        assertEquals(QueryAnswer.Permission("allow", null), m.reply(q.query, 0), "no toolUseId in the event: none sent")
        val expired = m.map(TerminalEvent.PermissionResult("Bash", "make", "expired")).single()
        assertEquals(TerminalContentKind.Answer, (expired as TerminalUpdate.Upsert).kind)
        assertEquals("Bash: request expired", expired.text)
        assertNull(m.reply(q.query, 0), "the result ends the pending requests")
        // agentd's question_answer without answers: the question ended unanswered.
        assertEquals("Question expired", (m.map(TerminalEvent.QuestionAnswer(emptyMap())).single() as TerminalUpdate.Upsert).text)
    }

    @Test
    fun aRequestNoLongerPendingIsDroppedAndTheSessionLeavesAwaitUser() {
        val m = mapper()
        val allow = listOf(PermissionOption("Allow", "allow"))
        val first = m.map(TerminalEvent.PermissionRequest("Bash", "make", "", "tu1", allow)).filterIsInstance<TerminalUpdate.Query>().single()
        val second = m.map(TerminalEvent.PermissionRequest("Bash", "make test", "", "tu2", allow)).filterIsInstance<TerminalUpdate.Query>().single()
        val out = m.stale(first.query, AgentState.Awaiting)
        assertTrue(out.any { it is TerminalUpdate.Upsert && it.kind == TerminalContentKind.Answer && it.text == "Request no longer pending" })
        assertEquals(TerminalUpdate.State(s, TerminalSessionState.AwaitUser), out.last(), "the other request still waits")
        assertNull(m.reply(first.query, 0))
        assertEquals(QueryAnswer.Permission("allow", "tu2"), m.reply(second.query, 0))
        assertEquals(TerminalUpdate.State(s, TerminalSessionState.Thinking), m.stale(second.query, AgentState.Busy).last())
        assertNull(m.reply(second.query, 0))
    }

    @Test
    fun aPromptTheLiveSessionRefusedStaysMarkedUnsent() {
        val out = mapper().undelivered("run the tests", "Session is waiting for an answer in the terminal")
        assertEquals(
            listOf(TerminalUpdate.Upsert(s, 1, TerminalContentKind.UserInput, "Not sent (Session is waiting for an answer in the terminal): run the tests")),
            out,
        )
    }

    @Test
    fun severalQuestionsAreAskedOneAfterTheOther() {
        val m = mapper()
        val questions = listOf(AgentQuestion("Which DB?", "DB", false, listOf("Postgres", "SQLite")), AgentQuestion("Migrate now?", "", false, listOf("Yes", "No")))
        val first = m.map(TerminalEvent.UserQuestion(questions, "tu2")).filterIsInstance<TerminalUpdate.Query>().single()
        assertEquals("DB: Which DB?", first.question)
        val next = assertIs<QueryAnswer.Next>(m.reply(first.query, 1))
        val second = next.updates.filterIsInstance<TerminalUpdate.Query>().single()
        assertEquals(listOf("Yes", "No"), second.options)
        assertEquals(QueryAnswer.Questions(mapOf("Which DB?" to "SQLite", "Migrate now?" to "Yes"), "tu2"), m.reply(second.query, 0))
        assertNull(m.reply(first.query, 0))
        assertEquals(QueryAnswer.Questions(mapOf("Which DB?" to "SQLite", "Migrate now?" to "No"), "tu2"), m.reply(second.query, 1), "pending until accepted")
        m.accepted(second.query)
        assertNull(m.reply(second.query, 0))
    }

    @Test
    fun theQueueKeepsOneFramePerItemAndTheLatestStateLast() = runTest {
        val q = UpdateQueue()
        q.offer(
            listOf(
                TerminalUpdate.State(s, TerminalSessionState.Thinking),
                TerminalUpdate.Upsert(s, 2, TerminalContentKind.AgentResult, "a"),
                TerminalUpdate.Upsert(s, 2, TerminalContentKind.AgentResult, "ab"),
                TerminalUpdate.Sync(s, begin = false),
                TerminalUpdate.State(s, TerminalSessionState.Idle),
            ),
        )
        val sent = mutableListOf<TerminalUpdate>()
        val drain = backgroundScope.launch { q.drain({ sent += it; PortResult.Ok }) { _, _ -> } }
        testScheduler.runCurrent()
        assertEquals(
            listOf(
                TerminalUpdate.Upsert(s, 2, TerminalContentKind.AgentResult, "ab"),
                TerminalUpdate.Sync(s, begin = false),
                TerminalUpdate.State(s, TerminalSessionState.Idle),
            ),
            sent,
        )
        drain.cancel()
    }

    @Test
    fun utf8PrefixNeverSplitsASurrogatePair() {
        assertEquals(0, utf8Prefix("😀", 3))
        assertEquals(2, utf8Prefix("😀a", 4))
        assertEquals(2, utf8Prefix("aéz", 3))
    }
}
