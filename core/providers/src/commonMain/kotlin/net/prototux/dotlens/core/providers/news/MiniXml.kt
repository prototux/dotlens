package net.prototux.nothingeven.core.providers.news

/**
 * A small, lenient XML tokenizer: enough for RSS 2.0 and Atom feeds in common code, where no XML parser is
 * available (no new dependency, D3). It skips the prolog, comments, processing instructions and DOCTYPE,
 * returns CDATA as text, decodes the predefined and numeric entities and strips namespace prefixes from names.
 * It does not check well-formedness beyond what it needs; unterminated markup throws [XmlException].
 */
internal class MiniXml(private val src: String) {
    sealed interface Event {
        data class Start(val name: String, val attrs: Map<String, String>, val selfClosing: Boolean) : Event
        data class End(val name: String) : Event
        data class Text(val text: String) : Event
    }

    private var pos = 0

    /** The next event, or null at the end of the input. */
    fun next(): Event? {
        while (pos < src.length) {
            if (src[pos] != '<') return text()
            when {
                src.startsWith("<!--", pos) -> skipPast("-->")
                src.startsWith("<![CDATA[", pos) -> return cdata()
                src.startsWith("<?", pos) -> skipPast("?>")
                src.startsWith("<!", pos) -> skipDeclaration()
                src.startsWith("</", pos) -> return endTag()
                else -> return startTag()
            }
        }
        return null
    }

    private fun text(): Event.Text {
        val end = src.indexOf('<', pos).let { if (it < 0) src.length else it }
        val raw = src.substring(pos, end)
        pos = end
        return Event.Text(decodeEntities(raw))
    }

    private fun cdata(): Event.Text {
        val start = pos + "<![CDATA[".length
        val end = src.indexOf("]]>", start).takeIf { it >= 0 } ?: throw XmlException("unterminated CDATA")
        pos = end + 3
        return Event.Text(src.substring(start, end))
    }

    private fun endTag(): Event.End {
        val end = src.indexOf('>', pos).takeIf { it >= 0 } ?: throw XmlException("unterminated end tag")
        val name = src.substring(pos + 2, end).trim()
        pos = end + 1
        return Event.End(localName(name))
    }

    private fun startTag(): Event.Start {
        var i = pos + 1
        val nameStart = i
        while (i < src.length && !src[i].isWhitespace() && src[i] != '>' && src[i] != '/') i++
        val name = src.substring(nameStart, i)
        if (name.isEmpty()) throw XmlException("empty tag name at $pos")
        val attrs = mutableMapOf<String, String>()
        while (true) {
            while (i < src.length && src[i].isWhitespace()) i++
            if (i >= src.length) throw XmlException("unterminated tag <$name")
            when (src[i]) {
                '>' -> { pos = i + 1; return Event.Start(localName(name), attrs, selfClosing = false) }
                '/' -> {
                    if (src.getOrNull(i + 1) != '>') throw XmlException("stray / in <$name")
                    pos = i + 2
                    return Event.Start(localName(name), attrs, selfClosing = true)
                }
                else -> i = attribute(i, name, attrs)
            }
        }
    }

    /** Reads `key="value"` (or `key='value'`, or a bare `key`) from [start]; returns the index after it. */
    private fun attribute(start: Int, tag: String, into: MutableMap<String, String>): Int {
        var i = start
        while (i < src.length && src[i] != '=' && src[i] != '>' && src[i] != '/' && !src[i].isWhitespace()) i++
        val key = localName(src.substring(start, i))
        while (i < src.length && src[i].isWhitespace()) i++
        if (src.getOrNull(i) != '=') {
            into[key] = ""
            return i
        }
        i++
        while (i < src.length && src[i].isWhitespace()) i++
        val quote = src.getOrNull(i)
        if (quote != '"' && quote != '\'') throw XmlException("unquoted attribute $key in <$tag")
        val end = src.indexOf(quote, i + 1).takeIf { it >= 0 } ?: throw XmlException("unterminated attribute in <$tag")
        into[key] = decodeEntities(src.substring(i + 1, end))
        return end + 1
    }

    private fun skipPast(marker: String) {
        val end = src.indexOf(marker, pos).takeIf { it >= 0 } ?: throw XmlException("unterminated $marker")
        pos = end + marker.length
    }

    /** `<!DOCTYPE ... [ internal subset ]>`: brackets may hold `>` characters. */
    private fun skipDeclaration() {
        var depth = 0
        var i = pos + 2
        while (i < src.length) {
            when (src[i]) {
                '[' -> depth++
                ']' -> depth--
                '>' -> if (depth <= 0) { pos = i + 1; return }
            }
            i++
        }
        throw XmlException("unterminated declaration")
    }

    private fun localName(name: String): String = name.substringAfter(':')
}

internal class XmlException(message: String) : IllegalArgumentException(message)

/** Predefined XML entities and numeric references; anything else (e.g. `&nbsp;` in a sloppy feed) is kept. */
internal fun decodeEntities(s: String): String {
    if ('&' !in s) return s
    val out = StringBuilder(s.length)
    var i = 0
    while (i < s.length) {
        val c = s[i]
        val semi = if (c == '&') s.indexOf(';', i).takeIf { it in (i + 2)..(i + MAX_ENTITY) } else null
        val decoded = semi?.let { entity(s.substring(i + 1, it)) }
        if (decoded != null) {
            out.append(decoded)
            i = semi + 1
        } else {
            out.append(c)
            i++
        }
    }
    return out.toString()
}

private const val MAX_ENTITY = 10

private fun entity(name: String): String? = when {
    name == "lt" -> "<"
    name == "gt" -> ">"
    name == "amp" -> "&"
    name == "quot" -> "\""
    name == "apos" -> "'"
    name.startsWith("#x") || name.startsWith("#X") -> name.substring(2).toIntOrNull(16)?.let(::codePoint)
    name.startsWith("#") -> name.substring(1).toIntOrNull()?.let(::codePoint)
    else -> null
}

private fun codePoint(cp: Int): String? = when {
    cp < 0 || cp > 0x10FFFF || cp in 0xD800..0xDFFF -> null
    cp < 0x10000 -> cp.toChar().toString()
    else -> {
        val v = cp - 0x10000
        charArrayOf((0xD800 + (v shr 10)).toChar(), (0xDC00 + (v and 0x3FF)).toChar()).concatToString()
    }
}
