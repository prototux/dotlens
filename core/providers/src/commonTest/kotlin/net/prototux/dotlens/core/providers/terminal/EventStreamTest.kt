package net.prototux.nothingeven.core.providers.terminal

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/** [EventStream] on scripted connections, in virtual time. */
class EventStreamTest {
    private fun event(id: Int, text: String) = listOf("id: $id", """data: {"type":"text_delta","text":"$text"}""", "")

    /** Each connect plays the next script; a script ending in null hangs instead of closing. */
    private class Server(vararg scripts: List<String?>) {
        private val left = ArrayDeque(scripts.toList())
        var connects = 0

        fun connect(): Flow<String> = flow {
            connects++
            val script = left.removeFirstOrNull() ?: throw TerminalHttpException(502, "gone")
            for (line in script) if (line == null) awaitCancellation() else emit(line)
        }
    }

    private fun texts(items: List<StreamItem>) =
        items.filterIsInstance<StreamItem.Event>().map { (it.event as TerminalEvent.TextDelta).text }

    @Test
    fun aReconnectReplaysTheBacklogAndDuplicatesAreDropped() = runTest {
        val server = Server(
            listOf(":ok", "") + event(1, "a") + event(2, "b"),
            // The replay repeats 1 and 2, then the stream goes on.
            listOf(":ok", "") + event(1, "a") + event(2, "b") + event(3, "c") + listOf<String?>(null),
        )
        val items = EventStream(server::connect).items().take(6).toList()
        assertEquals(
            listOf(StreamItem.Connected::class, StreamItem.Event::class, StreamItem.Event::class, StreamItem.Down::class,
                StreamItem.Connected::class, StreamItem.Event::class),
            items.map { it::class },
        )
        assertEquals(listOf("a", "b", "c"), texts(items))
        assertEquals("the server closed the stream", (items[3] as StreamItem.Down).why)
        assertEquals(listOf(1L, 2L, 3L), items.filterIsInstance<StreamItem.Event>().map { it.id })
        assertEquals(2, server.connects)
    }

    @Test
    fun fortyFiveSecondsWithoutALineIsADeadStream() = runTest {
        // Heartbeat comments keep it alive; then silence.
        val server = Server(listOf(":ok", "", ":heartbeat", "", ":heartbeat", "", null), listOf(null))
        val start = testScheduler.currentTime
        val items = EventStream(server::connect).items().take(2).toList()
        assertEquals(StreamItem.Connected, items[0])
        assertEquals("no data for 45s", assertIs<StreamItem.Down>(items[1]).why)
        assertEquals(45_000, testScheduler.currentTime - start)
    }

    @Test
    fun failuresBackOffAndTheHttpStatusIsReported() = runTest {
        val server = Server()
        val start = testScheduler.currentTime
        val items = EventStream(server::connect).items().take(4).toList()
        assertEquals(List(4) { StreamItem.Down("HTTP 502") }, items)
        // Down is reported before each back-off: 1 + 2 + 5 s have passed when the fourth arrives.
        assertEquals(8_000, testScheduler.currentTime - start)
    }

    @Test
    fun sseFramesKeepTheirIdAndJoinDataLines() {
        val p = SseParser()
        assertNull(p.line(":heartbeat"))
        assertNull(p.line(""))
        assertNull(p.line("id: 41"))
        assertNull(p.line("data: {\"a\":"))
        assertNull(p.line("data: 1}"))
        assertEquals(SseFrame("41", "{\"a\":\n1}"), p.line(""))
        p.line("data: x")
        assertEquals(SseFrame(null, "x"), p.line(""))
    }

    @Test
    fun eventsAreParsedFromTheApiVocabulary() {
        val perm = TerminalEvents.parse(
            """{"type":"permission_request","toolName":"Bash","description":"rm -rf build","detail":"cwd /src",""" +
                """"toolUseId":"t1","options":[{"text":"Allow","key":"allow"},{"text":"Always","key":"allowAlways"},{"key":"deny"}]}""",
        )
        assertEquals(
            TerminalEvent.PermissionRequest(
                "Bash", "rm -rf build", "cwd /src", "t1",
                listOf(PermissionOption("Allow", "allow"), PermissionOption("Always", "allowAlways"), PermissionOption("deny", "deny")),
            ),
            perm,
        )
        val q = TerminalEvents.parse(
            """{"type":"user_question","toolUseId":"t2","questions":[{"question":"Which DB?","header":"DB","multiSelect":false,""" +
                """"options":[{"label":"Postgres","description":"x"},{"label":"SQLite"}]}]}""",
        )
        assertEquals(TerminalEvent.UserQuestion(listOf(AgentQuestion("Which DB?", "DB", false, listOf("Postgres", "SQLite"))), "t2"), q)
        assertEquals(TerminalEvent.Status(Phase.ThinkStart), TerminalEvents.parse("""{"type":"status","state":"think_start","sessionId":"s"}"""))
        assertEquals(TerminalEvent.Result(false, "Interrupted by user"), TerminalEvents.parse("""{"type":"result","success":false,"text":"Interrupted by user"}"""))
        assertEquals(TerminalEvent.Other("running_stats"), TerminalEvents.parse("""{"type":"running_stats","durationMs":10}"""))
        assertNull(TerminalEvents.parse("not json"))
        assertNull(TerminalEvents.parse("""{"no":"type"}"""))
    }
}
