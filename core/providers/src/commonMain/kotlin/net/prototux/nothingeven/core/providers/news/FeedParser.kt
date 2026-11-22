package net.prototux.nothingeven.core.providers.news

/**
 * RSS 2.0 and Atom 1.0 items. Ported from evenapp v1 `backends/Info.kt` NewsClient.parse and python
 * `backends/info.py` parse_feed: channel/feed title as source, HTML stripped from summaries.
 */
internal object FeedParser {
    /** Throws [XmlException] on markup the tokenizer cannot read. */
    fun parse(xml: String, fallbackSource: String): List<NewsItem> {
        val reader = MiniXml(xml)
        val path = ArrayDeque<String>()
        val items = mutableListOf<NewsItem>()
        var source: String? = null
        var item: ItemBuilder? = null
        val text = StringBuilder()

        while (true) {
            when (val e = reader.next() ?: break) {
                is MiniXml.Event.Start -> {
                    if (e.name == "item" || e.name == "entry") item = ItemBuilder()
                    if (e.name == "link") item?.atomLink(e.attrs)
                    text.clear()
                    if (!e.selfClosing) path.addLast(e.name)
                }
                is MiniXml.Event.Text -> text.append(e.text)
                is MiniXml.Event.End -> {
                    val value = text.toString().trim()
                    text.clear()
                    val current = item
                    if (e.name == "item" || e.name == "entry") {
                        current?.build(source.orEmpty())?.let(items::add)
                        item = null
                    } else if (current != null) {
                        // Only direct children: an Atom <source><title> must not replace the entry title.
                        if (path.parentIs("item", "entry")) current.field(e.name, value)
                    } else if (e.name == "title" && source == null && path.parentIs("channel", "feed")) {
                        source = stripHtml(value).ifEmpty { null }
                    }
                    if (path.lastOrNull() == e.name) path.removeLast()
                }
            }
        }
        // Items are built before the channel title in feeds that put it last; give those the source too.
        val src = source ?: fallbackSource
        return items.map { if (it.source.isEmpty()) it.copy(source = src) else it }
    }

    /** True when the element being closed sits directly under one of [parents]. */
    private fun ArrayDeque<String>.parentIs(vararg parents: String): Boolean =
        size >= 2 && this[size - 2] in parents

    private class ItemBuilder {
        var title = ""
        var summary = ""
        var content = ""
        var link = ""
        var date = ""

        fun field(name: String, value: String) {
            when (name) {
                "title" -> title = value
                "description", "summary" -> summary = value
                "encoded", "content" -> content = value
                "link" -> if (link.isEmpty()) link = value
                "pubDate", "updated", "published", "date" -> if (date.isEmpty()) date = value
            }
        }

        /** Atom `<link href rel>`: the `alternate` (or rel-less) link is the article. */
        fun atomLink(attrs: Map<String, String>) {
            val href = attrs["href"] ?: return
            val rel = attrs["rel"]
            if (rel == null || rel == "alternate") link = href
        }

        fun build(source: String): NewsItem? {
            val t = stripHtml(title)
            if (t.isEmpty()) return null
            return NewsItem(
                title = t,
                source = source,
                summary = stripHtml(summary.ifEmpty { content }),
                link = link,
                published = FeedDates.parse(date),
            )
        }
    }
}

/** Ported from evenapp v1 python `_strip_html`: tags out, the usual entities decoded, whitespace collapsed. */
internal fun stripHtml(s: String): String =
    decodeEntities(s.replace(TAG, " ").replace("&nbsp;", " ")).replace(SPACES, " ").trim()

private val TAG = Regex("<[^>]+>")
private val SPACES = Regex("\\s+")
