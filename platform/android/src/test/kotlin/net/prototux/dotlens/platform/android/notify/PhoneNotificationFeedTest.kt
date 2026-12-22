package net.prototux.dotlens.platform.android.notify

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import net.prototux.dotlens.core.device.GlassesNotification
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class PhoneNotificationFeedTest {
    private val at = Instant.fromEpochSeconds(1_790_000_000)
    private val signal = PhoneNotification(
        key = "0|org.thoughtcrime.securesms|1|null|10123",
        packageName = "org.thoughtcrime.securesms",
        appName = "Signal",
        title = "Alice",
        text = "  See you at 6  ",
        subText = null,
        postedAt = at,
        ongoing = false,
        groupSummary = false,
    )

    private fun feed(allowed: Set<String>? = null) =
        PhoneNotificationFeed("net.prototux.dotlens") { allowed == null || it in allowed }

    @Test
    fun aPostedNotificationBecomesAnEvent() = runTest {
        val feed = feed()
        val events = mutableListOf<GlassesNotification>()
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { feed.events.collect { events += it } }

        assertTrue(feed.offer(signal))
        assertTrue(feed.offer(signal.copy(key = "other", text = "second", subText = "Family")))
        runCurrent()
        assertEquals(
            listOf(
                GlassesNotification(1, signal.packageName, "Signal", "Alice", "See you at 6", at),
                GlassesNotification(2, signal.packageName, "Signal", "Alice", "second", at, subtitle = "Family"),
            ),
            events,
        )
    }

    @Test
    fun aDismissedNotificationIsReportedOnceByItsEventsId() = runTest {
        val feed = feed()
        val gone = mutableListOf<Long>()
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { feed.dismissed.collect { gone += it } }
        feed.offer(signal)
        feed.offer(signal.copy(text = "changed"))
        feed.removed(signal.key)
        feed.removed(signal.key)
        feed.removed("never seen")
        runCurrent()
        assertEquals(listOf(2L), gone)
        assertTrue(feed.offer(signal.copy(text = "changed")), "posted again after it was dismissed")
    }

    @Test
    fun noiseIsDropped() {
        val feed = feed()
        assertFalse(feed.offer(signal.copy(packageName = "net.prototux.dotlens")), "our own service notification")
        assertFalse(feed.offer(signal.copy(ongoing = true)), "media, navigation")
        assertFalse(feed.offer(signal.copy(groupSummary = true)), "the children arrive on their own")
        assertFalse(feed.offer(signal.copy(title = " ", text = null)), "nothing to show")
    }

    @Test
    fun repostsWithTheSameContentAreDropped() {
        val feed = feed()
        assertTrue(feed.offer(signal))
        assertFalse(feed.offer(signal.copy(postedAt = at + 1.seconds)))
        assertTrue(feed.offer(signal.copy(text = "See you at 7")), "an update with new content")
    }

    @Test
    fun theAllowedAppsListFilters() {
        val feed = feed(allowed = setOf("com.fsck.k9"))
        assertFalse(feed.offer(signal))
        assertTrue(feed.offer(signal.copy(key = "k9", packageName = "com.fsck.k9", appName = "K-9 Mail")))
    }
}
