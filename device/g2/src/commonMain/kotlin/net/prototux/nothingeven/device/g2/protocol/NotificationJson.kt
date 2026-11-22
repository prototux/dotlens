package net.prototux.nothingeven.device.g2.protocol

/**
 * The two JSON documents the file service carries for notifications (`PROTOCOL_NATIVE.md` §10).
 * Built by hand: the documents are tiny and :device:g2 has no JSON dependency.
 */
object NotificationJson {
    /** Firmware field caps in bytes (`PROTOCOL_NATIVE.md` §10, decoded from firmware). */
    const val SHORT_MAX = 63
    const val MESSAGE_MAX = 511
    const val DISPLAY_NAME_MAX = 31

    /** The firmware keeps at most this many whitelist entries. */
    const val WHITELIST_MAX = 100

    class Content(
        val msgId: Long,
        val appId: String,
        val displayName: String,
        val title: String,
        val subtitle: String,
        val message: String,
        val epochSeconds: Long,
        /** Local wall time, `YYYYMMDDTHHMMSS`. */
        val localDate: String,
    )

    /** `{"android_notification":{...}}` in the field order of v1 `notification_json`. */
    fun notification(c: Content): ByteArray = buildString {
        append("{\"android_notification\":{")
        append("\"msg_id\":").append(c.msgId).append(',')
        append("\"action\":0,")
        field("app_identifier", c.appId.utf8Prefix(SHORT_MAX)).append(',')
        field("title", c.title.utf8Prefix(SHORT_MAX)).append(',')
        field("subtitle", c.subtitle.utf8Prefix(SHORT_MAX)).append(',')
        field("message", c.message.utf8Prefix(MESSAGE_MAX)).append(',')
        append("\"time_s\":").append(c.epochSeconds).append(',')
        field("date", c.localDate).append(',')
        field("display_name", c.displayName.utf8Prefix(DISPLAY_NAME_MAX))
        append("}}")
    }.encodeToByteArray()

    /**
     * The whitelist file (fileType 0). Calls, messages, calendar and mail stay enabled as in the official
     * app's capture (§8); only the app list varies.
     */
    fun whitelist(apps: List<Pair<String, String>>): ByteArray {
        require(apps.size <= WHITELIST_MAX) { "at most $WHITELIST_MAX apps, got ${apps.size}" }
        return buildString {
            append("{\"calendar_enable\":true,\"call_enable\":true,\"msg_enable\":true,\"ios_mail_enable\":true,")
            append("\"app\":{\"enable\":true,\"list\":[")
            apps.forEachIndexed { i, (id, name) ->
                if (i > 0) append(',')
                append('{')
                field("id", id).append(',')
                field("name", name)
                append('}')
            }
            append("]}}")
        }.encodeToByteArray()
    }

    private fun StringBuilder.field(name: String, value: String): StringBuilder =
        append('"').append(name).append("\":").append(quote(value))

    internal fun quote(s: String): String = buildString(s.length + 2) {
        append('"')
        for (ch in s) {
            when {
                ch == '"' -> append("\\\"")
                ch == '\\' -> append("\\\\")
                ch == '\n' -> append("\\n")
                ch == '\r' -> append("\\r")
                ch == '\t' -> append("\\t")
                ch < ' ' -> append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                else -> append(ch)
            }
        }
        append('"')
    }
}

/** The longest prefix whose UTF-8 encoding fits [maxBytes], never splitting a code point. */
internal fun String.utf8Prefix(maxBytes: Int): String {
    if (encodeToByteArray().size <= maxBytes) return this
    var bytes = 0
    var end = 0
    while (end < length) {
        val cp = if (this[end].isHighSurrogate() && end + 1 < length) 2 else 1
        val size = substring(end, end + cp).encodeToByteArray().size
        if (bytes + size > maxBytes) break
        bytes += size
        end += cp
    }
    return substring(0, end)
}
