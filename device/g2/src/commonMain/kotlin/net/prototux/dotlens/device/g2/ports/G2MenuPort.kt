package net.prototux.nothingeven.device.g2.ports

import kotlin.time.Duration
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.MenuPort
import net.prototux.nothingeven.core.device.NativeApp
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.plugins.HubMenuEntry
import net.prototux.nothingeven.core.link.FramePurpose
import net.prototux.nothingeven.device.g2.link.StepAction
import net.prototux.nothingeven.device.g2.link.StepOutcome
import net.prototux.nothingeven.device.g2.plugins.HubMenu
import net.prototux.nothingeven.device.g2.protocol.G2MenuApp
import net.prototux.nothingeven.device.g2.protocol.MenuMessages
import net.prototux.nothingeven.device.g2.protocol.ServiceTable
import net.prototux.nothingeven.device.g2.transport.G2Request
import net.prototux.nothingeven.device.g2.transport.G2Transport
import net.prototux.nothingeven.device.g2.transport.toPortResult

/**
 * The glasses' launcher (SID 3), served under [MenuPort.Key].
 * The firmware keeps the menu in its KV store (`PROTOCOL_NATIVE.md` §3.1), but it is re-sent after a reconnect
 * like the other state until a capture shows that is not needed.
 */
class G2MenuPort(private val transport: G2Transport, private val timeout: Duration) : MenuPort {
    private val lock = Mutex()

    @kotlin.concurrent.Volatile
    private var shown: HubMenu.Layout? = null

    /** The built-in entries as last accepted by the glasses (after [MenuMessages.layout]); null before the first push. */
    val menu: List<G2MenuApp>? get() = shown?.builtIns

    /** Replaces the launcher with [apps], topped up to the firmware's 5-10 entries ([MenuMessages.layout]). */
    override suspend fun setMenu(apps: List<NativeApp>): PortResult = setMenu(apps, emptyList())

    /** [apps] then the phone-owned [hub] entries (plugins), within the firmware's 5-10 entries ([HubMenu.layout]). */
    override suspend fun setMenu(apps: List<NativeApp>, hub: List<HubMenuEntry>): PortResult = lock.withLock {
        val layout = HubMenu.layout(apps.map(G2MenuApp::of), hub)
        val result = transport.send(request(layout, FramePurpose.Content)).toPortResult()
        if (result == PortResult.Ok) shown = layout
        result
    }

    /** Revive step: the last accepted menu again, on the right lens. */
    val reviveMenu: StepAction = revive@{ lens ->
        if (lens != Lens.Right) return@revive StepOutcome.Skipped("the menu is driven on the right lens")
        lock.withLock {
            val layout = shown ?: return@withLock StepOutcome.Skipped("no menu set yet")
            when (val r = transport.send(request(layout, FramePurpose.Init)).toPortResult()) {
                PortResult.Ok -> StepOutcome.Passed
                else -> StepOutcome.Failed(r.toString())
            }
        }
    }

    // OS_RESPONSE_MENU_INFO's respValue has unknown semantics (§3.4), so any matched reply counts as accepted.
    private fun request(layout: HubMenu.Layout, purpose: FramePurpose) =
        G2Request(ServiceTable.MENU, timeout = timeout, purpose = purpose) { HubMenu.menu(it, layout) }
}
