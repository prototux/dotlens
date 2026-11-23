package net.prototux.nothingeven.core.features.notifications

import net.prototux.nothingeven.core.device.NotificationApp
import net.prototux.nothingeven.core.device.NotificationDisplay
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
    val display: NotificationDisplay = NotificationDisplay(),
    /** D57: every app is forwarded and the glasses' own filter is off; [allowed] is kept for when it goes off. */
    val forwardAll: Boolean = false,
) {
    private val allowedIds = allowed.mapTo(HashSet()) { it.appId }

    fun allows(appId: String): Boolean = forwardAll || appId in allowedIds

    /** What the glasses' filter gets: every app, or the allow list. */
    val glassesFilter: GlassesFilter get() = if (forwardAll) GlassesFilter.AllApps else GlassesFilter.Listed(allowed)

    companion object {
        val schema = SettingsSchema(
            listOf(
                // Off by default, as in v1: notifications are personal data leaving the phone.
                Feature.enabledField(default = false),
                // v1 key: [notifications] apps = [["org.example.app", "Name"], ...]. Empty forwards nothing.
                SettingField("apps", SettingType.Pairs, "Allowed apps", default = SettingValue.Pairs(emptyList())),
                // D57: `[notifications] forward_all`, off by default.
                SettingField("forward_all", SettingType.Flag, "Forward all apps", default = SettingValue.Flag(false)),
                SettingField("burst", SettingType.Integer, "Burst size", default = SettingValue.Integer(3), range = 1.0..20.0),
                SettingField(
                    "burst_window_s", SettingType.Real, "Burst window (s)",
                    default = SettingValue.Real(10.0), range = 1.0..600.0,
                ),
                SettingField("queue_max", SettingType.Integer, "Waiting at most", default = SettingValue.Integer(10), range = 1.0..100.0),
                // How the glasses show them (G2 NOTIFICATION_CTRL); `[notifications]` auto_display, display_seconds,
                // do_not_disturb in config.toml.
                SettingField("auto_display", SettingType.Flag, "Show on arrival", default = SettingValue.Flag(true)),
                SettingField(
                    "display_seconds", SettingType.Integer, "Shown for (s)",
                    default = SettingValue.Integer(NotificationDisplay.DEFAULT_SECONDS.toLong()), range = 1.0..60.0,
                ),
                SettingField("do_not_disturb", SettingType.Flag, "Do not disturb", default = SettingValue.Flag(false)),
            ),
        )

        fun from(v: SettingValues) = NotificationsConfig(
            allowed = v.pairs("apps").distinctBy { it.first }.map { (id, name) -> NotificationApp(id, name, enabled = true) },
            burst = v.int("burst").toInt(),
            window = v.real("burst_window_s").seconds,
            queueMax = v.int("queue_max").toInt(),
            display = NotificationDisplay(
                autoDisplay = v.flag("auto_display"),
                displaySeconds = v.int("display_seconds").toInt(),
                doNotDisturb = v.flag("do_not_disturb"),
            ),
            forwardAll = v.flag("forward_all"),
        )
    }
}

/** What the glasses' own app filter is set to (G2: the whitelist switch, then the whitelist file). */
internal sealed interface GlassesFilter {
    data object AllApps : GlassesFilter

    data class Listed(val apps: List<NotificationApp>) : GlassesFilter
}
