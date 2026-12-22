package net.prototux.dotlens.core.features

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.StateFlow
import net.prototux.dotlens.core.device.GlassesDriver
import net.prototux.dotlens.core.device.GlassesEvent
import net.prototux.dotlens.core.device.GlassesNotification
import net.prototux.dotlens.core.device.GlassesStatus
import net.prototux.dotlens.core.device.Port
import net.prototux.dotlens.core.device.PortKey
import net.prototux.dotlens.core.net.FeatureId
import net.prototux.dotlens.core.providers.Providers
import net.prototux.dotlens.core.providers.settings.SettingField
import net.prototux.dotlens.core.providers.settings.SettingType
import net.prototux.dotlens.core.providers.settings.SettingValue
import net.prototux.dotlens.core.providers.settings.SettingValues
import net.prototux.dotlens.core.providers.settings.SettingsSchema
import kotlin.time.Clock
import kotlin.time.TimeSource

/**
 * One glasses app fed by the phone (PLAN §2.1). The [FeatureHost] calls [run] once the glasses are ready and
 * the [requires] ports exist, cancels it when the link drops and calls it again after the revive, so [run]
 * starts from scratch every time and runs until cancelled.
 */
interface Feature {
    val id: FeatureId
    val requires: Set<PortKey<*>>

    /** Must contain the [ENABLED] flag; the host only runs the feature while it is true. */
    val settings: SettingsSchema

    suspend fun run(ctx: FeatureContext)

    companion object {
        const val ENABLED = "enabled"

        fun enabledField(default: Boolean) =
            SettingField(ENABLED, SettingType.Flag, "Enabled", default = SettingValue.Flag(default))
    }
}

/**
 * What a running feature sees: the driver's ports and events (never wire, BLE or HTTP types), the configured
 * providers, its own validated settings, and time. [timeSource] is monotonic (virtual in tests), [clock] is
 * wall time for what the glasses display.
 */
class FeatureContext(
    private val driver: GlassesDriver,
    val providers: Providers,
    val settings: StateFlow<SettingValues>,
    val clock: Clock,
    val timeSource: TimeSource.WithComparableMarks,
    /** Phone notifications from the platform listener (Android NotificationListener, desktop D-Bus). */
    val phoneNotifications: Flow<GlassesNotification>,
    val log: (String) -> Unit,
    /** The ids of [phoneNotifications] the user has dismissed on the phone. */
    val dismissedNotifications: Flow<Long> = emptyFlow(),
) {
    val status: StateFlow<GlassesStatus> get() = driver.status
    val events: Flow<GlassesEvent> get() = driver.events

    fun <P : Port> port(key: PortKey<P>): P? = driver.port(key)
}

/** Raw per-feature settings from the TOML config (:core:data); the host validates them against the schema. */
fun interface FeatureConfigSource {
    fun settings(id: FeatureId): Flow<Map<String, SettingValue>>
}
