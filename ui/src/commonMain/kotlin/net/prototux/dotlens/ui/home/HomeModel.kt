package net.prototux.dotlens.ui.home

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import net.prototux.dotlens.core.device.GlassesModel
import net.prototux.dotlens.core.device.GlassesSettings
import net.prototux.dotlens.core.device.GlassesStatus
import net.prototux.dotlens.core.device.Hand
import net.prototux.dotlens.core.device.Lens
import net.prototux.dotlens.core.device.Pairing
import net.prototux.dotlens.core.device.RingStatus
import net.prototux.dotlens.core.device.SettingChange
import net.prototux.dotlens.core.link.LinkState
import net.prototux.dotlens.ui.common.ActionStatus
import net.prototux.dotlens.ui.common.ActionTracker
import net.prototux.dotlens.ui.graph.AppGraph
import net.prototux.dotlens.ui.graph.BackendMode
import net.prototux.dotlens.ui.graph.Guidance
import net.prototux.dotlens.ui.graph.Outcome
import net.prototux.dotlens.ui.graph.SessionApp
import net.prototux.dotlens.ui.graph.toOutcome
import net.prototux.dotlens.ui.model.Feature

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
    val model: GlassesModel = GlassesModel.G2,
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
    val sessions: SessionsUi = SessionsUi(),
    /** Enabled dashboard widgets, in the glasses' order. */
    val widgets: List<String> = emptyList(),
    val actions: ActionStatus = ActionStatus(),
) {
    val wear: Wear get() = Wear.of(wearing)

    val connected: Boolean get() = glasses == Connection.Connected

    /** The lower lens: what runs out first. Null until a lens reports. */
    val battery: Int? get() = lenses.mapNotNull { it.battery }.minOrNull()
}

/** The session apps as Home shows them: what runs now (with its detail line) and which are off in Settings. */
data class SessionsUi(
    val running: Set<SessionApp> = emptySet(),
    val off: Set<SessionApp> = emptySet(),
    /** The script on the glasses while Teleprompt runs. */
    val script: String? = null,
    val guidance: Guidance? = null,
) {
    fun detail(app: SessionApp): String? = when (app) {
        SessionApp.Teleprompt -> script
        SessionApp.Navigate -> guidance?.let { "${it.instruction} · to ${it.destination.name}" }
        else -> null
    }
}

class HomeModel(private val graph: AppGraph, scope: CoroutineScope) {
    private val actions = ActionTracker(scope)
    private val devices = graph.devices

    private val device = combine(devices.pairing, devices.glasses, devices.ring, devices.glassesSettings) { p, g, r, s ->
        DeviceSnapshot(p, g, r, s)
    }

    private val apps = graph.apps

    private val sessions = combine(apps.sessions.running, graph.settings.settings, apps.teleprompt.showing, apps.navigate.guidance) { r, s, script, g ->
        SessionsUi(r, SessionApp.entries.filterTo(mutableSetOf()) { !s.feature(it.feature).enabled }, script, g)
    }

    private val extras = combine(sessions, graph.settings.settings) { s, settings ->
        s to settings.dashboard.widgets.filter { it.enabled }.map { it.kind.label }
    }

    val state: StateFlow<HomeUi> =
        combine(device, devices.mode, devices.backendError, extras, actions.status) { d, mode, error, x, a ->
            d.toUi(mode, error, a).copy(sessions = x.first, widgets = x.second)
        }.stateIn(scope, SharingStarted.Eagerly, HomeUi())

    /** Starts [app] on the glasses; Teleprompt and Navigate open their screens instead (the UI does that). */
    fun start(app: SessionApp) {
        val problem = when {
            app in state.value.sessions.off -> "${app.label} is turned off in Settings > Features"
            !state.value.connected -> "Connect the glasses first"
            else -> null
        }
        if (problem != null) actions.report(startName(app), Outcome.Failed(problem)) else actions.run(startName(app)) { apps.sessions.start(app) }
    }

    fun stop(app: SessionApp) = actions.run(stopName(app)) { apps.sessions.stop(app) }

    /**
     * Says why nothing would show instead of sending: with notifications off the glasses get no allow list and
     * drop the test notification without telling us (hardware test 1, I113).
     */
    fun sendTestNotification() {
        val s = graph.settings.settings.value
        val problem = when {
            !s.feature(Feature.Notifications).enabled -> "Notifications are turned off in Settings > Features"
            !s.notifications.enabled -> "Notifications are off: turn on \"Show notifications on the glasses\" in Apps > Notifications"
            else -> null
        }
        if (problem != null) {
            actions.report(TEST_NOTIFICATION, Outcome.Failed(problem))
        } else {
            actions.run(TEST_NOTIFICATION) { devices.sendTestNotification().toOutcome() }
        }
    }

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
            model = pairing?.model ?: GlassesModel.G2,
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

        fun startName(app: SessionApp) = "Start ${app.label}"
        fun stopName(app: SessionApp) = "Stop ${app.label}"
    }
}

/** The Settings > Features switch each session app obeys. */
val SessionApp.feature: Feature get() = when (this) {
    SessionApp.Conversate -> Feature.Conversate
    SessionApp.Translate -> Feature.Translate
    SessionApp.Transcribe -> Feature.Transcribe
    SessionApp.Brief -> Feature.Brief
    SessionApp.Teleprompt -> Feature.Teleprompt
    SessionApp.Navigate -> Feature.Navigate
}
