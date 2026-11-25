package net.prototux.nothingeven.core.features.plugins

import net.prototux.nothingeven.core.device.Container
import net.prototux.nothingeven.core.device.ContainerSurface
import net.prototux.nothingeven.core.device.PortKey

/**
 * Our own glasses app, drawn by the phone on an EvenHub page (D36, own-system half; D42: no Hub-app bridge).
 * Plugins are compiled in and listed in a [PluginRegistry]; there is no runtime loading. **Unstable until the
 * architect accepts the shape (D6).**
 *
 * The [PluginHost] opens [page], then calls [run] with the open surface; [run] draws (preferably through
 * [PluginContext.frames], which coalesces updates), reads [PluginContext.input] and returns when the plugin is
 * done. The host cancels [run] when the user stops the plugin or the glasses close the page, then closes the
 * page. An exception ends the plugin and is shown to the user; the host does not restart it.
 */
interface GlassesPlugin {
    /** Stable and lower-case (`pong`): scopes the plugin's storage and names it in logs. */
    val id: String

    /** Shown on the phone and, shortened to the device's limit, in the glasses menu. */
    val name: String

    val icon: PluginIcon

    /** Ports the plugin uses besides its page; a plugin is offered only on glasses that have them all. */
    val requires: Set<PortKey<*>> get() = emptySet()

    /** The page the host opens before [run]; it must follow the device's page rules (G2: `HubPageRules`). */
    val page: List<Container>

    suspend fun run(surface: ContainerSurface, context: PluginContext)
}

/**
 * Icons from Even's published design guideline set (`v1/assets/even-ui`, MIT packaging, PLAN §3; the artwork's
 * own licence caveat is in that folder's README). The UI holds the drawings; this only names one.
 */
enum class PluginIcon(val source: String) {
    EvenHub("Menu Bar Icons/Even hub Menu.svg"),
    TimeCounting("Feature & Function Icons/Time Counting.svg"),
    Services("Feature & Function Icons/Services.svg"),
}
