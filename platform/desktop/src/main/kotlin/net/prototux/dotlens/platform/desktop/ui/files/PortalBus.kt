package net.prototux.nothingeven.platform.desktop.ui.files

import kotlinx.coroutines.Deferred

/** The two `org.freedesktop.portal.FileChooser` methods the picker uses. */
internal enum class PortalMethod { OpenFile, SaveFile }

/** The picker's view of the FileChooser `options` vardict; the bus maps it to D-Bus variants. */
internal data class PortalOptions(
    val multiple: Boolean = false,
    /** FileChooser version 3 and later. */
    val directory: Boolean = false,
    /** SaveFile only: the suggested file name. */
    val currentName: String? = null,
    val filters: List<FileFilter> = emptyList(),
)

/** `Response(u response, a{sv} results)` of an `org.freedesktop.portal.Request`: [code] 0 = chosen, 1 = cancelled. */
internal data class PortalResponse(val code: Int, val uris: List<String>)

/**
 * One request: [response] completes on the Response signal. [close] releases it, always called once the caller
 * is done; a dialog still open is withdrawn.
 */
internal interface PendingRequest {
    val response: Deferred<PortalResponse>
    fun close()
}

/**
 * The xdg-desktop-portal FileChooser (flatpak.github.io/xdg-desktop-portal, FileChooser portal) with plain
 * Kotlin types, so the picker logic is testable without a bus. Calls throw [FilePickerException].
 */
internal interface PortalBus : AutoCloseable {
    /** The FileChooser interface version (the `version` property). */
    fun version(): Int

    /** Subscribes to the request's Response before calling, so a fast answer is not missed. */
    fun start(method: PortalMethod, title: String, options: PortalOptions): PendingRequest
}
