package net.prototux.nothingeven.ui.home

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import net.prototux.nothingeven.core.device.GlassesSettings
import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.Hand
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.device.RingStatus
import net.prototux.nothingeven.core.device.SettingChange
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.ui.common.ActionStatus
import net.prototux.nothingeven.ui.common.ActionTracker
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.BackendMode
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.toOutcome

data class LensUi(val lens: Lens, val link: LinkState?, val connection: Connection, val battery: Int?, val firmware: String?)

data class RingUi(
    val connection: Connection,
    val battery: Int?,
    val firmware: String?,
    val charging: Boolean?,
    val wearing: Boolean? = null,
    val hand: Hand? = null,
)

/** Whether the glasses are on the head, as one line for Home. */
enum class Wear(val label: String) {
    Worn("Worn"),
    NotWorn("Not worn"),
    Unknown("Wear not reported"),
    ;

    companion object {
        fun of(wearing: Boolean?): Wear = when (wearing) {
            true -> Worn
            false -> NotWorn
            null -> Unknown
        }
    }
}

data class HomeUi(
    val mode: BackendMode = BackendMode.Bluetooth,
    val backendError: String? = null,
    val glasses: Connection = Connection.NotPaired,
    val lenses: List<LensUi> = emptyList(),
    val charging: Boolean? = null,
    val wearing: Boolean? = null,
    val inCase: Boolean? = null,
    val caseBattery: Int? = null,
    /** Null when no ring is paired. */
    val ring: RingUi? = null,
    val silentMode: Boolean? = null,
    /** As the glasses last reported it; with it off the firmware may not report wear at all (unverified). */
    val wearDetection: Boolean? = null,
    val actions: ActionStatus = ActionStatus(),
) {
    val wear: Wear get() = Wear.of(wearing)

    val connected: Boolean get() = glasses == Connection.Connected
}

class HomeModel(private val graph: AppGraph, scope: CoroutineScope) {
    private val actions = ActionTracker(scope)
    private val devices = graph.devices

    private val device = combine(devices.pairing, devices.glasses, devices.ring, devices.glassesSettings) { p, g, r, s ->
        DeviceSnapshot(p, g, r, s)
    }

    val state: StateFlow<HomeUi> =
        combine(device, devices.mode, devices.backendError, actions.status) { d, mode, error, a -> d.toUi(mode, error, a) }
            .stateIn(scope, SharingStarted.Eagerly, HomeUi())

    fun sendTestNotification() = actions.run(TEST_NOTIFICATION) { devices.sendTestNotification().toOutcome() }

    fun refreshDashboard() = actions.run(REFRESH_DASHBOARD) { devices.refreshDashboard().toOutcome() }

    fun toggleSilentMode() = actions.run(SILENT_MODE) {
        val current = state.value.silentMode
            ?: return@run Outcome.Failed("Silent mode not reported by the glasses yet")
        devices.applySetting(SettingChange.SilentMode(!current)).toOutcome()
    }

    fun dismissNotice() = actions.dismiss()

    private class DeviceSnapshot(val pairing: Pairing?, val glasses: GlassesStatus, val ring: RingStatus?, val settings: GlassesSettings?)

    private fun DeviceSnapshot.toUi(mode: BackendMode, error: String?, a: ActionStatus): HomeUi {
        val paired = pairing?.lenses?.keys?.containsAll(Lens.entries) == true
        return HomeUi(
            mode = mode,
            backendError = error,
            glasses = LinkSummary.ofGlasses(paired, glasses.links),
            lenses = if (!paired) emptyList() else Lens.entries.map { lens ->
                val link = glasses.links[lens]
                LensUi(lens, link, LinkSummary.of(link), glasses.battery[lens], glasses.firmware[lens])
            },
            charging = glasses.charging,
            wearing = glasses.wearing,
            inCase = glasses.inCase,
            caseBattery = glasses.caseBattery,
            ring = ring?.let { RingUi(LinkSummary.of(it.link), it.battery, it.firmware, it.charging, it.wearing, it.hand) },
            silentMode = settings?.silentMode,
            wearDetection = settings?.wearDetection,
            actions = a,
        )
    }

    companion object {
        const val TEST_NOTIFICATION = "Test notification"
        const val REFRESH_DASHBOARD = "Refresh dashboard"
        const val SILENT_MODE = "Silent mode"
    }
}
