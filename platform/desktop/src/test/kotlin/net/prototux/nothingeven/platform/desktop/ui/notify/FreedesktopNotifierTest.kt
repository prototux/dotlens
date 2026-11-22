package net.prototux.nothingeven.platform.desktop.ui.notify

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FreedesktopNotifierTest {
    private class FakeServer(val caps: List<String> = listOf("actions", "body")) : NotificationsBus {
        data class Sent(val replacesId: Int, val summary: String, val body: String, val actions: List<String>)

        val sent = mutableListOf<Sent>()
        var handler: ((Int, String) -> Unit)? = null
        var down = false
        private var next = 100

        override fun capabilities() = caps

        override fun notify(appName: String, replacesId: Int, summary: String, body: String, actions: List<String>): Int {
            if (down) throw NotificationsException("server gone")
            sent += Sent(replacesId, summary, body, actions)
            return if (replacesId != 0) replacesId else next++
        }

        override fun onAction(onAction: (Int, String) -> Unit): AutoCloseable {
            handler = onAction
            return AutoCloseable { handler = null }
        }

        override fun close() = Unit
    }

    @Test
    fun theSameKeyReplacesTheEarlierNotification() {
        val server = FakeServer()
        val notifier = FreedesktopNotifier(server, {}, {})
        notifier.show(DesktopNotification("even-ai", "Even AI", "first"))
        notifier.show(DesktopNotification("notes", "Notes", "conflict"))
        notifier.show(DesktopNotification("even-ai", "Even AI", "second"))
        assertEquals(listOf(0, 0, 100), server.sent.map { it.replacesId })
        assertEquals(listOf("default", "Open"), server.sent.first().actions)
    }

    @Test
    fun clickingOneOfOursOpensTheWindow() {
        val server = FakeServer()
        var opened = 0
        val notifier = FreedesktopNotifier(server, { opened++ }, {})
        notifier.show(DesktopNotification("even-ai", "Even AI", "answer"))
        server.handler!!(100, "default")
        server.handler!!(7, "default") // another app's notification
        assertEquals(1, opened)
        notifier.close()
        assertEquals(null, server.handler)
    }

    @Test
    fun withoutActionsNothingIsOfferedOrSubscribed() {
        val server = FakeServer(caps = listOf("body"))
        FreedesktopNotifier(server, {}, {}).show(DesktopNotification("k", "t", "b"))
        assertEquals(emptyList(), server.sent.single().actions)
        assertEquals(null, server.handler)
    }

    @Test
    fun aFailedCallIsReportedNotThrown() {
        val log = mutableListOf<String>()
        val server = FakeServer().apply { down = true }
        assertFalse(FreedesktopNotifier(server, {}, log::add).show(DesktopNotification("k", "t", "b")))
        assertTrue(log.single().contains("server gone"))
    }

    @Test
    fun bodiesAreCutAndEscapedForMarkupServers() {
        assertEquals("a &lt;b&gt; &amp; c", FreedesktopNotifier.bodyOf("a <b> & c", markup = true))
        assertEquals("a <b>", FreedesktopNotifier.bodyOf("a <b>", markup = false))
        val long = FreedesktopNotifier.bodyOf("x".repeat(1000), markup = false)
        assertEquals(FreedesktopNotifier.MAX_BODY, long.length)
        assertTrue(long.endsWith("…"))
    }
}
