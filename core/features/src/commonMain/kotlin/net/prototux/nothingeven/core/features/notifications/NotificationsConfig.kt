package net.prototux.nothingeven.core.features.notifications

import net.prototux.nothingeven.core.device.NotificationApp
import net.prototux.nothingeven.core.features.Feature
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** At most [burst] notifications per [window]; up to [queueMax] wait, the oldest is dropped beyond that. */
internal data class NotificationsConfig(
    val allowed: List<NotificationApp>,
    val burst: Int,
    val window: Duration,
    val queueMax: Int,
) {
    private val allowedIds = allowed.mapTo(HashSet()) { it.appId }

    fun allows(appId: String): Boolean = appId in allowedIds

    companion object {
        val schema = SettingsSchema(
            listOf(
                // Off by default, as in v1: notifications are personal data leaving the phone.
                Feature.enabledField(default = false),
                // v1 key: [notifications] apps = [["org.example.app", "Name"], ...]. Empty forwards nothing.
                SettingField("apps", SettingType.Pairs, "Allowed apps", default = SettingValue.Pairs(emptyList())),
                SettingField("burst", SettingType.Integer, "Burst size", default = SettingValue.Integer(3), range = 1.0..20.0),
                SettingField(
                    "burst_window_s", SettingType.Real, "Burst window (s)",
                    default = SettingValue.Real(10.0), range = 1.0..600.0,
                ),
                SettingField("queue_max", SettingType.Integer, "Waiting at most", default = SettingValue.Integer(10), range = 1.0..100.0),
            ),
        )

        fun from(v: SettingValues) = NotificationsConfig(
            allowed = v.pairs("apps").distinctBy { it.first }.map { (id, name) -> NotificationApp(id, name, enabled = true) },
            burst = v.int("burst").toInt(),
            window = v.real("burst_window_s").seconds,
            queueMax = v.int("queue_max").toInt(),
        )
    }
}
