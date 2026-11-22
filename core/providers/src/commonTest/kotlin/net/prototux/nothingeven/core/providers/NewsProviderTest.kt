package net.prototux.nothingeven.core.providers

import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.providers.news.FeedDates
import net.prototux.nothingeven.core.providers.news.RssConfig
import net.prototux.nothingeven.core.providers.news.RssFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Instant

class NewsProviderTest {
    private val rss = """<?xml version="1.0" encoding="UTF-8"?>
        <!DOCTYPE rss [ <!ENTITY x "y"> ]>
        <rss version="2.0" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:content="http://purl.org/rss/1.0/modules/content/">
          <channel>
            <title>Home &amp; World</title>
            <image><title>logo</title></image>
            <!-- a comment with <tags> -->
            <item>
              <title>Older story</title>
              <link>https://news.example/1</link>
              <description><![CDATA[<p>Rain&nbsp;expected <b>today</b></p>]]></description>
              <pubDate>Sat, 21 Nov 2026 09:00:00 +0100</pubDate>
            </item>
            <item>
              <title>Undated story</title>
              <content:encoded>&lt;i&gt;Body&lt;/i&gt;</content:encoded>
            </item>
          </channel>
        </rss>"""

    private val atom = """<feed xmlns="http://www.w3.org/2005/Atom">
          <title type="text">Atom Daily</title>
          <entry>
            <title>Newest story</title>
            <link rel="self" href="https://atom.example/self"/>
            <link rel="alternate" href="https://atom.example/a"/>
            <source><title>Elsewhere</title></source>
            <summary>Short</summary>
            <updated>2026-11-22T08:00:00Z</updated>
          </entry>
        </feed>"""

    private fun handler(feeds: Map<String, String>) = MockHttp { req ->
        feeds[req.url.toString()]?.let { respondText(it) } ?: respondText("gone", HttpStatusCode.NotFound)
    }

    @Test
    fun feedsAreMergedNewestFirstWithTheirChannelTitles() = runTest {
        val http = handler(mapOf("https://news.example/rss" to rss, "https://atom.example/feed" to atom))
        val provider = RssFactory.create(RssConfig(listOf("https://news.example/rss", "https://atom.example/feed"), 10), http)

        val items = provider.headlines().ok().value
        assertEquals(listOf("Newest story", "Older story", "Undated story"), items.map { it.title })
        assertEquals("Atom Daily", items[0].source)
        assertEquals("https://atom.example/a", items[0].link)
        assertEquals("Home & World", items[1].source)
        assertEquals("Rain expected today", items[1].summary)
        assertEquals(Instant.parse("2026-11-21T08:00:00Z"), items[1].published)
        assertEquals("Body", items[2].summary)
        assertNull(items[2].published)
    }

    @Test
    fun maxItemsCapsTheMergedList() = runTest {
        val http = handler(mapOf("https://news.example/rss" to rss))
        val items = RssFactory.create(RssConfig(listOf("https://news.example/rss"), 1), http).headlines().ok().value
        assertEquals(listOf("Older story"), items.map { it.title })
    }

    @Test
    fun aDeadFeedIsAProblemWhileTheOthersShow() = runTest {
        val http = handler(mapOf("https://atom.example/feed" to atom))
        val result = RssFactory.create(RssConfig(listOf("https://dead.example/rss?token=abc", "https://atom.example/feed"), 10), http)
            .headlines().ok()
        assertEquals(1, result.value.size)
        val problem = assertIs<ProviderError.Http>(result.problems.single())
        assertEquals(404, problem.status)
    }

    @Test
    fun whenEveryFeedFailsTheResultFailsAndMalformedXmlIsABadResponse() = runTest {
        val http = handler(mapOf("https://bad.example/rss" to "<rss><channel><title>x</title><item><title>y"))
        // An unterminated document still yields nothing usable: no item ends, so nothing is returned.
        assertEquals(emptyList(), RssFactory.create(RssConfig(listOf("https://bad.example/rss"), 5), http).headlines().ok().value)

        val broken = handler(mapOf("https://bad.example/rss" to "<rss><item><title a=b>y</title></item></rss>"))
        val error = RssFactory.create(RssConfig(listOf("https://bad.example/rss"), 5), broken).headlines().failed()
        assertIs<ProviderError.BadResponse>(error)
    }

    @Test
    fun feedDatesReadRfc822AndRfc3339() {
        assertEquals(Instant.parse("2026-11-22T15:00:00Z"), FeedDates.parse("Sun, 22 Nov 2026 10:00:00 EST"))
        assertEquals(Instant.parse("2026-11-22T10:00:00Z"), FeedDates.parse("22 Nov 26 10:00 GMT"))
        assertEquals(Instant.parse("2026-11-22T08:30:00Z"), FeedDates.parse("2026-11-22T10:30:00+02:00"))
        assertNull(FeedDates.parse("yesterday"))
        assertNull(FeedDates.parse("Sun, 31 Feb 2026 10:00:00 GMT"))
    }
}
