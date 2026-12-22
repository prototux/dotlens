package net.prototux.dotlens.core.features.notifications

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.prototux.dotlens.core.device.GlassesNotification
import net.prototux.dotlens.core.device.NotificationPort
import net.prototux.dotlens.core.device.PortKey
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.features.Feature
import net.prototux.dotlens.core.features.FeatureContext
import net.prototux.dotlens.core.net.FeatureId
import net.prototux.dotlens.core.providers.settings.SettingsSchema
import kotlin.time.Duration

/** Counters since the app started, for the UI. */
data class NotificationStats(
    val forwarded: Int = 0,
    /** From an app that is not allowed. */
    val filtered: Int = 0,
    /** Replaced by a newer version while waiting. */
    val coalesced: Int = 0,
    /** Dropped because the queue was full. */
    val dropped: Int = 0,
    val failed: Int = 0,
    val lastFailure: PortResult? = null,
    /** Result of the last allow-list push to the glasses. */
    val allowList: PortResult? = null,
)

/**
 * Forwards phone notifications from allowed apps to the glasses, or from every app with `forward_all` (D57; an
 * empty allow list forwards nothing). The allow list also goes to the glasses (G2: `notify_whitelist.json`), or
 * their filter is switched off for `forward_all`, on every connect and whenever it changes. Bursts are paced: at most `burst`
 * per `burst_window_s`, the rest wait in a small queue.
 */
class NotificationsFeature : Feature {
    override val id = ID
    override val requires: Set<PortKey<*>> = setOf(NotificationPort)
    override val settings: SettingsSchema = NotificationsConfig.schema

    private val statsState = MutableStateFlow(NotificationStats())
    val stats: StateFlow<NotificationStats> = statsState.asStateFlow()

    override suspend fun run(ctx: FeatureContext) {
        val port = ctx.port(NotificationPort) ?: return
        val queueLock = Mutex()
        val queue = NotificationQueue(capacity = config(ctx).queueMax)
        val wake = Channel<Unit>(Channel.CONFLATED)
        coroutineScope {
            launch {
                ctx.settings.map { NotificationsConfig.from(it).glassesFilter }.distinctUntilChanged().collect { pushFilter(port, it, ctx) }
            }
            // Re-sent on every change; the driver also sends it again on every connect.
            launch {
                ctx.settings.map { NotificationsConfig.from(it).display }.distinctUntilChanged().collect { d ->
                    val r = port.setDisplay(d)
                    if (r != PortResult.Ok && r != PortResult.Unsupported) ctx.log("notifications: display settings not set: $r")
                }
            }
            launch {
                ctx.phoneNotifications.collect { n ->
                    if (!config(ctx).allows(n.appId)) {
                        statsState.update { it.copy(filtered = it.filtered + 1) }
                        return@collect
                    }
                    val offer = queueLock.withLock { queue.offer(n) }
                    when (offer) {
                        NotificationQueue.Offer.Queued -> Unit
                        NotificationQueue.Offer.Coalesced -> statsState.update { it.copy(coalesced = it.coalesced + 1) }
                        NotificationQueue.Offer.DroppedOldest -> statsState.update { it.copy(dropped = it.dropped + 1) }
                    }
                    wake.trySend(Unit)
                }
            }
            launch {
                ctx.dismissedNotifications.collect { id ->
                    // One still waiting must not turn up after it was dismissed.
                    if (!queueLock.withLock { queue.remove(id) }) port.remove(id)
                }
            }
            sendLoop(ctx, port, wake) { queueLock.withLock { queue.poll() } }
        }
    }

    private suspend fun sendLoop(ctx: FeatureContext, port: NotificationPort, wake: Channel<Unit>, next: suspend () -> GlassesNotification?) {
        val limiter = BurstLimiter(ctx.timeSource)
        while (true) {
            wake.receive()
            while (true) {
                // Wait for a slot before taking the next one, so updates keep coalescing while we wait.
                val cfg = config(ctx)
                val wait = limiter.waitTime(cfg.burst, cfg.window)
                if (wait > Duration.ZERO) delay(wait)
                val n = next() ?: break
                limiter.record()
                send(port, n, ctx)
            }
        }
    }

    private suspend fun send(port: NotificationPort, n: GlassesNotification, ctx: FeatureContext) {
        when (val r = port.notify(n)) {
            PortResult.Ok -> statsState.update { it.copy(forwarded = it.forwarded + 1) }
            else -> {
                ctx.log("notifications: ${n.appId} not shown: $r")
                statsState.update { it.copy(failed = it.failed + 1, lastFailure = r) }
            }
        }
    }

    /** D57: "Forward all apps" turns the glasses' filter off ([NotificationPort.allowAllApps]); else the allow list. */
    private suspend fun pushFilter(port: NotificationPort, filter: GlassesFilter, ctx: FeatureContext) {
        val r = when (filter) {
            GlassesFilter.AllApps -> port.allowAllApps()
            is GlassesFilter.Listed -> port.setAllowed(filter.apps)
        }
        if (r != PortResult.Ok) ctx.log("notifications: glasses filter (${if (filter == GlassesFilter.AllApps) "all apps" else "allow list"}) not set: $r")
        statsState.update { it.copy(allowList = r) }
    }

    private fun config(ctx: FeatureContext) = NotificationsConfig.from(ctx.settings.value)

    companion object {
        val ID = FeatureId("notifications")
    }
}
