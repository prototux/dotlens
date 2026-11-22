package net.prototux.nothingeven.ui.model

/** A CalDAV collection; the password is a secret. */
data class CalDavAccount(
    /** The collection URL, e.g. `https://dav.example/remote.php/dav/calendars/me/tasks/`. */
    val url: String = "",
    val username: String = "",
) {
    val configured: Boolean get() = url.isNotBlank()
}

/** QuickList back-ends (D30). */
enum class QuickListBackendId(override val config: String, val label: String, val help: String) : ConfigValue {
    CalDav("caldav", "CalDAV", "Tasks (VTODO) on your CalDAV server, read and written directly"),
    AndroidTasks("android_tasks", "Android task app", "OpenTasks or Tasks.org on this phone, synced by DAVx5 or the app itself"),
    Local("local", "This device", "Kept in the app's database only"),
}

/** Android task providers (research notes_tasks.md §3: `org.dmfs.tasks`, `org.tasks.api`). */
enum class TaskProviderApp(override val config: String, val label: String) : ConfigValue {
    Auto("auto", "The first one installed"),
    OpenTasks("opentasks", "OpenTasks"),
    TasksOrg("tasks_org", "Tasks.org"),
}

data class QuickListSettings(
    val backend: QuickListBackendId = QuickListBackendId.Local,
    val account: CalDavAccount = CalDavAccount(),
    val taskApp: TaskProviderApp = TaskProviderApp.Auto,
)

/** Notes back-ends (D29). */
enum class NotesBackendId(override val config: String, val label: String, val help: String) : ConfigValue {
    MarkdownFolder("markdown_folder", "Markdown folder", "One .md file per note in a folder you pick (Markor, Obsidian, Syncthing)"),
    CalDavJournal("caldav_journal", "CalDAV journal", "VJOURNAL entries on your CalDAV server (jtx Board compatible)"),
    Local("local", "This device", "Kept in the app's database only"),
}

data class NotesSettings(
    val backend: NotesBackendId = NotesBackendId.Local,
    /** What the platform's picker returned: a SAF tree URI on Android, a directory path on desktop. */
    val folder: String = "",
    val account: CalDavAccount = CalDavAccount(),
) {
    /** [folder] as shown: a SAF tree URI's document id (`primary:Notes`), else the path. */
    val folderLabel: String get() = folderLabel(folder)
}

internal fun folderLabel(folder: String): String {
    if (!folder.startsWith("content://")) return folder
    val id = folder.substringAfterLast("/tree/", "").substringBefore('/')
    return percentDecode(id).ifEmpty { folder }
}

/** `%3A` -> `:`; malformed escapes are kept as written. */
internal fun percentDecode(s: String): String {
    val bytes = mutableListOf<Byte>()
    val out = StringBuilder()
    fun flush() {
        if (bytes.isNotEmpty()) out.append(bytes.toByteArray().decodeToString())
        bytes.clear()
    }
    var i = 0
    while (i < s.length) {
        val hex = if (s[i] == '%' && i + 2 < s.length) s.substring(i + 1, i + 3).toIntOrNull(16) else null
        if (hex != null) {
            bytes += hex.toByte()
            i += 3
        } else {
            flush()
            out.append(s[i])
            i++
        }
    }
    flush()
    return out.toString()
}
