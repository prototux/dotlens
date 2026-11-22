package net.prototux.nothingeven.core.data.config

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * QuickList (decision D30). [backend]: `local` (this app's database), `caldav` (one VTODO collection at
 * [caldavUrl]) or `android_tasks` (the OpenTasks or Tasks.org provider, synced by DAVx5; Android only).
 * [nativeSync] is v1's key: mirror the list on the glasses. The CalDAV password is the secret [CALDAV_PASSWORD].
 * New sections need no migration step: an older file gets the defaults.
 */
@Serializable
data class QuickListConfig(
    val backend: String = "local",
    @SerialName("native_sync") val nativeSync: Boolean = true,
    @SerialName("caldav_url") val caldavUrl: String = "",
    @SerialName("caldav_username") val caldavUsername: String = "",
    /** `auto` (the first installed), `opentasks` or `tasks_org`. */
    @SerialName("android_provider") val androidProvider: String = "auto",
    /** The provider's list to use; null: the first writable one. */
    @SerialName("android_list_id") val androidListId: Long? = null,
    /** Show ticked tasks on the glasses too (after the open ones). */
    @SerialName("show_done") val showDone: Boolean = true,
    /** How often the back-end is read again for changes made elsewhere. */
    @SerialName("poll_s") val pollS: Int = 300,
) {
    companion object {
        val BACKENDS = setOf("local", "caldav", "android_tasks")
        val ANDROID_PROVIDERS = setOf("auto", "opentasks", "tasks_org")
        const val CALDAV_PASSWORD = "quicklist.caldav_password"
    }
}

/**
 * Notes and QuickNote (decision D29). [backend]: `local` (this app's database), `markdown_folder` ([folder]: a
 * directory path on the desktop, the SAF tree URI the user picked on Android) or `caldav_journal` (one VJOURNAL
 * collection at [caldavUrl], jtx Board compatible). The CalDAV password is the secret [CALDAV_PASSWORD].
 */
@Serializable
data class NotesConfig(
    val backend: String = "local",
    val folder: String = "",
    @SerialName("caldav_url") val caldavUrl: String = "",
    @SerialName("caldav_username") val caldavUsername: String = "",
) {
    companion object {
        val BACKENDS = setOf("local", "markdown_folder", "caldav_journal")
        const val CALDAV_PASSWORD = "notes.caldav_password"
    }
}
