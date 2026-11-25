package net.prototux.nothingeven.core.providers.tasks.caldav

import net.prototux.nothingeven.core.providers.news.MiniXml

/** WebDAV/CalDAV bodies for one collection of VTODO or VJOURNAL resources (RFC 4791 §7.8, RFC 4918 §9.1). */
internal object DavXml {
    const val CONTENT_TYPE = "application/xml; charset=utf-8"

    /** Depth 0 on the collection: is it a calendar, and which components does it take. */
    val COLLECTION_PROPFIND = """
        <?xml version="1.0" encoding="utf-8"?>
        <d:propfind xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav">
          <d:prop><d:resourcetype/><d:displayname/><c:supported-calendar-component-set/></d:prop>
        </d:propfind>
    """.trimIndent()

    /** Every [component] resource of the collection with its ETag and data. */
    fun query(component: String): String = """
        <?xml version="1.0" encoding="utf-8"?>
        <c:calendar-query xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav">
          <d:prop><d:getetag/><c:calendar-data/></d:prop>
          <c:filter><c:comp-filter name="VCALENDAR"><c:comp-filter name="$component"/></c:comp-filter></c:filter>
        </c:calendar-query>
    """.trimIndent()

    /**
     * One `<response>`. [components] lists `supported-calendar-component-set` entries (empty when not asked
     * or not reported, which RFC 4791 §5.2.3 reads as "any").
     */
    data class Response(
        val href: String,
        val etag: String?,
        val data: String?,
        val name: String?,
        val calendar: Boolean,
        val components: Set<String>,
    )

    /** Throws `XmlException` on unterminated markup. Only `200` propstats count (a 404 propstat is "absent"). */
    fun multistatus(xml: String): List<Response> {
        val out = mutableListOf<Response>()
        val parser = MiniXml(xml)
        val path = ArrayDeque<String>()
        var r: Builder? = null
        var stat: Builder? = null
        while (true) {
            when (val e = parser.next() ?: break) {
                is MiniXml.Event.Start -> {
                    when (e.name) {
                        "response" -> r = Builder()
                        "propstat" -> stat = Builder()
                        "calendar" -> if (path.lastOrNull() == "resourcetype") stat?.calendar = true
                        "comp" -> if (path.lastOrNull() == "supported-calendar-component-set") e.attrs["name"]?.let { stat?.components?.add(it) }
                    }
                    if (!e.selfClosing) path.addLast(e.name)
                }
                is MiniXml.Event.End -> {
                    path.removeLastOrNull()
                    when (e.name) {
                        "propstat" -> stat?.takeIf { it.ok }?.let { r?.merge(it) }.also { stat = null }
                        "response" -> r?.build()?.let(out::add).also { r = null }
                    }
                }
                is MiniXml.Event.Text -> when (path.lastOrNull()) {
                    "href" -> if (stat == null) r?.href?.append(e.text.trim())
                    "status" -> stat?.status?.append(e.text)
                    "getetag" -> stat?.etag?.append(e.text.trim())
                    "calendar-data" -> stat?.data?.append(e.text)
                    "displayname" -> stat?.name?.append(e.text)
                    else -> Unit
                }
            }
        }
        return out
    }

    private class Builder {
        val href = StringBuilder()
        val status = StringBuilder()
        val etag = StringBuilder()
        val data = StringBuilder()
        val name = StringBuilder()
        var calendar = false
        val components = mutableSetOf<String>()

        /** `HTTP/1.1 200 OK`; a propstat without a status line is taken as 200 (lenient). */
        val ok: Boolean get() = status.isBlank() || " 200" in status

        fun merge(s: Builder) {
            etag.append(s.etag)
            data.append(s.data)
            name.append(s.name)
            calendar = calendar || s.calendar
            components += s.components
        }

        fun build(): Response? = href.toString().takeIf { it.isNotEmpty() }?.let {
            Response(
                it,
                etag.toString().ifEmpty { null },
                data.toString().ifBlank { null },
                name.toString().trim().ifEmpty { null },
                calendar,
                components.toSet(),
            )
        }
    }
}
