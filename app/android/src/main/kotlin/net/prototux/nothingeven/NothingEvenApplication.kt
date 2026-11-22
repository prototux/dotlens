package net.prototux.nothingeven

import android.app.Application
import kotlinx.coroutines.flow.StateFlow
import net.prototux.nothingeven.platform.android.link.ForegroundType
import net.prototux.nothingeven.platform.android.link.WakePolicy
import net.prototux.nothingeven.platform.android.nav.CoMapsNavigation
import net.prototux.nothingeven.platform.android.notify.PhoneNotificationFeed
import net.prototux.nothingeven.service.GlassesHost
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.live.GlassesSession

/** Owns the one [AndroidGraph] of the process; the system-created service and listener find it here. */
class NothingEvenApplication : Application(), GlassesHost, PhoneNotificationFeed.Host, CoMapsNavigation.Host {
    internal val graph: AndroidGraph by lazy { AndroidGraph(this) }

    override val sessions: StateFlow<GlassesSession?> get() = graph.sessions
    override val wakePolicy: WakePolicy get() = graph.wakePolicy
    override val micForeground: ForegroundType get() = graph.micForeground
    override val locationForeground: ForegroundType get() = graph.locationForeground
    override val notificationFeed: PhoneNotificationFeed get() = graph.notificationFeed
    override val coMaps: CoMapsNavigation get() = graph.coMaps

    override suspend fun exportLinkMetrics(): Outcome = graph.exportLinkMetrics()
}
