package net.prototux.nothingeven.core.data.config

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * QuickList (decision D30). [backend]: `local` (this app's database), `caldav` (one VTODO collection, signed in
 * with the CalDAV account [caldavAccount]) or `android_tasks` (the OpenTasks or Tasks.org provider, synced by
 * DAVx5; Android only). [nativeSync] is v1's key: mirror the list on the glasses.
 */
@Serializable
data class QuickListConfig(
    val backend: String = "local",
    @SerialName("native_sync") val nativeSync: Boolean = true,
    /** The task list's collection URL; empty: the account's own URL (D44). */
    @SerialName("caldav_url") val caldavUrl: String = "",
    /** The `caldav_account` provider id the task list signs in with (`caldav`, `caldav-2`); empty: the first. */
    @SerialName("caldav_account") val caldavAccount: String = "",
    /** Schema 2's user name, read only so the schema-3 migration can move it to the account; never written. */
    @SerialName("caldav_username") val legacyCaldavUsername: String? = null,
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

        /** Schema 2's secret; schema 3 moves it to the account's `password` ([SecretMoves]). */
        const val CALDAV_PASSWORD = "quicklist.caldav_password"
    }
}

/**
 * Notes and QuickNote (decision D29). [backend]: `local` (this app's database), `markdown_folder` ([folder]: a
 * directory path on the desktop, the SAF tree URI the user picked on Android) or `caldav_journal` (one VJOURNAL
 * collection, jtx Board compatible, signed in with the CalDAV account [caldavAccount]).
 */
@Serializable
data class NotesConfig(
    val backend: String = "local",
    val folder: String = "",
    /** The journal's collection URL; empty: the account's own URL (D44). */
    @SerialName("caldav_url") val caldavUrl: String = "",
    /** The `caldav_account` provider id the journal signs in with (`caldav`, `caldav-2`); empty: the first. */
    @SerialName("caldav_account") val caldavAccount: String = "",
    /** Schema 2's user name, read only so the schema-3 migration can move it to the account; never written. */
    @SerialName("caldav_username") val legacyCaldavUsername: String? = null,
) {
    companion object {
        val BACKENDS = setOf("local", "markdown_folder", "caldav_journal")

        /** Schema 2's secret; schema 3 moves it to the account's `password` ([SecretMoves]). */
        const val CALDAV_PASSWORD = "notes.caldav_password"
    }
}
