package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import net.prototux.nothingeven.core.features.FeatureConfigSource
import net.prototux.nothingeven.core.features.dashboard.DashboardFeature
import net.prototux.nothingeven.core.features.notifications.NotificationsFeature
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.NetSettings
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.ui.model.AppSettings
import net.prototux.nothingeven.ui.model.Feature
import net.prototux.nothingeven.ui.model.WidgetKind
import net.prototux.nothingeven.core.features.Feature as RunnableFeature

/**
 * The features read the screens' [AppSettings] (decision I24) until :core:data maps them to the TOML config.
 * Only what the screens can set is mapped; every other key keeps its schema default.
 */
class SettingsFeatureConfig(private val settings: StateFlow<AppSettings>) : FeatureConfigSource {
    override fun settings(id: FeatureId): Flow<Map<String, SettingValue>> =
        settings.map { featureValues(it, id) }.distinctUntilChanged()
}

internal fun featureValues(s: AppSettings, id: FeatureId): Map<String, SettingValue> = when (id) {
    NotificationsFeature.ID -> mapOf(
        RunnableFeature.ENABLED to SettingValue.Flag(s.feature(Feature.Notifications).enabled && s.notifications.enabled),
        "apps" to SettingValue.Pairs(s.notifications.apps.filter { it.enabled }.map { it.appId to it.name }),
    )
    DashboardFeature.ID -> mapOf(
        RunnableFeature.ENABLED to SettingValue.Flag(s.feature(Feature.Dashboard).enabled),
        "widgets" to SettingValue.TextList(s.dashboard.widgets.filter { it.enabled }.map { it.kind.featureKey }),
        "refresh_s" to SettingValue.Real(s.dashboard.refreshMinutes * 60.0),
    )
    else -> emptyMap()
}

/** The dashboard feature's widget key (`DashboardConfig` in :core:features). */
internal val WidgetKind.featureKey: String get() = name.lowercase()

/** `EvenAi` -> `even_ai`: the id the net policy and the config tables use for a feature. */
val Feature.id: FeatureId get() = FeatureId(name.replace(Regex("(?<=[a-z])(?=[A-Z])"), "_").lowercase())

/**
 * What :core:net enforces: Even's cloud only for features with both switches on, and cleartext only to the
 * hosts of `http://` and `ws://` endpoints the user entered (D9: user-listed hosts).
 */
fun AppSettings.netSettings(): NetSettings = NetSettings(
    evenCloud = evenCloud,
    evenCloudFeatures = Feature.entries.filter { mayUseEvenCloud(it) }.mapTo(mutableSetOf()) { it.id },
    cleartextHosts = endpoints.values.mapNotNullTo(mutableSetOf()) { cleartextHost(it.url) },
)

internal fun cleartextHost(url: String): String? {
    val u = url.trim()
    val scheme = listOf("http://", "ws://").firstOrNull { u.startsWith(it, ignoreCase = true) } ?: return null
    val authority = u.substring(scheme.length).substringBefore('/').substringBefore('?').substringAfterLast('@')
    val host = if (authority.startsWith('[')) authority.substringBefore(']').removePrefix("[") else authority.substringBefore(':')
    return host.lowercase().takeIf { it.isNotEmpty() }
}
