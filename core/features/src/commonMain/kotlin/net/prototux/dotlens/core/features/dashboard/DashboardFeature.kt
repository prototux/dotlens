package net.prototux.nothingeven.core.features.dashboard

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import net.prototux.nothingeven.core.device.DashboardPort
import net.prototux.nothingeven.core.device.PortKey
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.features.Feature
import net.prototux.nothingeven.core.features.FeatureContext
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.providers.settings.SettingsSchema

/**
 * The native head-up dashboard (G2 SID 1). On each connect: clear-all (when configured, so stale data from
 * the official app goes, `PROTOCOL_NATIVE.md` §2.4), then a full push; afterwards a refresh every
 * `refresh_s`, at once when the settings change, or on [refreshNow].
 */
class DashboardFeature : Feature {
    override val id = ID
    override val requires: Set<PortKey<*>> = setOf(DashboardPort)
    override val settings: SettingsSchema = DashboardConfig.schema

    private val statusState = MutableStateFlow(DashboardStatus())
    val status: StateFlow<DashboardStatus> = statusState.asStateFlow()

    private val manual = Channel<Unit>(Channel.CONFLATED)

    /** Refresh now (the UI's refresh button); ignored while the feature is not running. */
    fun refreshNow() {
        manual.trySend(Unit)
    }

    override suspend fun run(ctx: FeatureContext) {
        val port = ctx.port(DashboardPort) ?: return
        statusState.value = DashboardStatus()
        if (DashboardConfig.from(ctx.settings.value).clearOnConnect) clearAll(ctx)
        // A request that arrived while we were not running is stale.
        manual.tryReceive()
        coroutineScope {
            val changed = Channel<Unit>(Channel.CONFLATED)
            launch { ctx.settings.drop(1).collect { changed.send(Unit) } }
            val refresher = DashboardRefresher(port, ctx, statusState)
            while (true) {
                val cfg = DashboardConfig.from(ctx.settings.value)
                refresher.refresh(cfg)
                withTimeoutOrNull(cfg.refresh) {
                    select {
                        changed.onReceive {}
                        manual.onReceive {}
                    }
                }
            }
        }
    }

    private suspend fun clearAll(ctx: FeatureContext) {
        val result = ctx.port(DashboardPort)?.clearAll() ?: PortResult.Unsupported
        if (result != PortResult.Ok) ctx.log("dashboard: clear-all $result")
        statusState.update { it.copy(cleared = result) }
    }

    companion object {
        val ID = FeatureId("dashboard")

        /** Quotes beyond this are not pushed (the settings screen warns). */
        const val MAX_STOCKS = DashboardRefresher.MAX_STOCKS
    }
}
