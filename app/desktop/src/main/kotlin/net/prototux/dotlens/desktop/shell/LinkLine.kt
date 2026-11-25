package net.prototux.nothingeven.desktop.shell

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.device.RingStatus
import net.prototux.nothingeven.ui.graph.BackendMode
import net.prototux.nothingeven.ui.graph.DeviceBackend
import net.prototux.nothingeven.ui.home.Connection
import net.prototux.nothingeven.ui.home.LinkSummary

/** The four looks of the window and tray icon. */
internal enum class LinkGlyph { Off, Connecting, Connected, Attention }

/** The link as the window title, the tray tooltip and the icon show it; words from the Home screen's [LinkSummary]. */
internal data class LinkLine(
    val glasses: Connection = Connection.NotPaired,
    /** Null when no ring is paired. */
    val ring: Connection? = null,
    val mode: BackendMode = BackendMode.Bluetooth,
    val backendError: String? = null,
) {
    private val glassesText: String
        get() = when {
            backendError != null -> if (mode == BackendMode.Simulator) "Simulator unavailable" else "Bluetooth unavailable"
            else -> glasses.label
        }

    private val ringText: String? get() = ring?.let { "Ring ${it.label.lowercase()}" }

    /** `NothingEven — Connected · Ring connecting`; the simulator is named so it is never mistaken for hardware. */
    val title: String
        get() = buildString {
            append(APP)
            if (mode == BackendMode.Simulator) append(" (simulator)")
            append(" — ").append(glassesText)
            ringText?.let { append(" · ").append(it) }
        }

    /** The title plus the backend's own error; one line, as not every tray shows line breaks. */
    val tooltip: String
        get() = listOfNotNull(title, backendError).joinToString(" · ")

    val glyph: LinkGlyph
        get() = when {
            backendError != null || glasses == Connection.Error || ring == Connection.Error -> LinkGlyph.Attention
            glasses == Connection.Connected -> LinkGlyph.Connected
            glasses == Connection.Connecting -> LinkGlyph.Connecting
            else -> LinkGlyph.Off
        }

    companion object {
        const val APP = "NothingEven"

        fun of(pairing: Pairing?, glasses: GlassesStatus, ring: RingStatus?, mode: BackendMode, backendError: String?): LinkLine {
            val paired = pairing?.lenses?.keys?.containsAll(Lens.entries) == true
            return LinkLine(LinkSummary.ofGlasses(paired, glasses.links), ring?.let { LinkSummary.of(it.link) }, mode, backendError)
        }

        /** Follows [devices] for as long as [scope] lives. */
        fun follow(devices: DeviceBackend, scope: CoroutineScope): StateFlow<LinkLine> =
            combine(devices.pairing, devices.glasses, devices.ring, devices.mode, devices.backendError) { p, g, r, m, e ->
                of(p, g, r, m, e)
            }.stateIn(scope, SharingStarted.Eagerly, LinkLine(mode = devices.mode.value))
    }
}
