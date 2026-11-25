package net.prototux.nothingeven.core.providers.calendar

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import net.prototux.nothingeven.core.providers.news.MiniXml
import kotlin.time.Instant

/** CalDAV request bodies (RFC 4791) and the multistatus answers (RFC 4918 §13), read with [MiniXml]. */
internal object CalDavXml {
    const val CONTENT_TYPE = "application/xml; charset=utf-8"

    val PROPFIND = """
        <?xml version="1.0" encoding="utf-8"?>
        <d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/><d:displayname/></d:prop></d:propfind>
    """.trimIndent()

    /** Events with an instance in [from]..[until]; the server returns whole resources and [IcsParser] expands them. */
    fun calendarQuery(from: Instant, until: Instant): String = """
        <?xml version="1.0" encoding="utf-8"?>
        <c:calendar-query xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav">
          <d:prop><c:calendar-data/></d:prop>
          <c:filter><c:comp-filter name="VCALENDAR"><c:comp-filter name="VEVENT">
            <c:time-range start="${utc(from)}" end="${utc(until)}"/>
          </c:comp-filter></c:comp-filter></c:filter>
        </c:calendar-query>
    """.trimIndent()

    /** One `<response>`: [calendar] when its resourcetype holds `<calendar/>`; [data] is its calendar-data. */
    data class Response(val href: String, val name: String?, val calendar: Boolean, val data: String?)

    /** Throws `XmlException` on unterminated markup. Namespace prefixes are ignored, as [MiniXml] strips them. */
    fun multistatus(xml: String): List<Response> {
        val out = mutableListOf<Response>()
        val parser = MiniXml(xml)
        val path = ArrayDeque<String>()
        var current: Builder? = null
        while (true) {
            when (val e = parser.next() ?: break) {
                is MiniXml.Event.Start -> {
                    if (e.name == "response") current = Builder()
                    if (e.name == "calendar" && path.lastOrNull() == "resourcetype") current?.calendar = true
                    if (!e.selfClosing) path.addLast(e.name)
                }
                is MiniXml.Event.End -> {
                    path.removeLastOrNull()
                    if (e.name == "response") {
                        current?.build()?.let(out::add)
                        current = null
                    }
                }
                is MiniXml.Event.Text -> when (path.lastOrNull()) {
                    "href" -> current?.href?.append(e.text.trim())
                    "displayname" -> current?.name?.append(e.text)
                    "calendar-data" -> current?.data?.append(e.text)
                    else -> Unit
                }
            }
        }
        return out
    }

    private class Builder {
        val href = StringBuilder()
        val name = StringBuilder()
        val data = StringBuilder()
        var calendar = false

        fun build(): Response? = href.toString().takeIf { it.isNotEmpty() }?.let {
            Response(it, name.toString().trim().ifEmpty { null }, calendar, data.toString().ifBlank { null })
        }
    }

    /** `20261122T090000Z`, the form `time-range` takes. */
    fun utc(t: Instant): String {
        val d = t.toLocalDateTime(TimeZone.UTC)
        fun p(v: Int, n: Int = 2) = v.toString().padStart(n, '0')
        return "${p(d.year, 4)}${p(d.month.ordinal + 1)}${p(d.day)}T${p(d.hour)}${p(d.minute)}${p(d.second)}Z"
    }
}
