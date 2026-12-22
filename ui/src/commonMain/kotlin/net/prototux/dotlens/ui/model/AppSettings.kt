package net.prototux.dotlens.ui.model

import net.prototux.dotlens.core.device.NotificationApp

enum class ThemeId(val label: String) { Material("Material 3"), Nothing("Dot matrix"), Even("Even-style") }

enum class DarkMode(val label: String) { System("System"), Light("Light"), Dark("Dark") }

/**
 * The app's settings as the screens edit them. This is the UI model; the persisted form (TOML with the v1
 * keys, D5) belongs to :core:data, which maps to and from it.
 */
data class AppSettings(
    /** Nothing by default: the design direction for P6. */
    val theme: ThemeId = ThemeId.Nothing,
    val darkMode: DarkMode = DarkMode.System,
    /** Android 12+ wallpaper colours for the Material theme. */
    val dynamicColor: Boolean = true,
    /** The Even-cloud master switch (D8): OFF by default; when off no feature may reach Even's servers. */
    val evenCloud: Boolean = false,
    val features: Map<Feature, FeatureSettings> = Feature.entries.associateWith { FeatureSettings(enabled = it != Feature.Brief) },
    val endpoints: Map<EndpointKind, Endpoint> = emptyMap(),
    val dashboard: DashboardSettings = DashboardSettings(),
    val notifications: NotificationSettings = NotificationSettings(),
    val evenAi: EvenAiSettings = EvenAiSettings(),
    val providers: ProviderSettings = ProviderSettings(),
    /** Conversate, Translate, Navigate and the other P5 apps. */
    val apps: AppsSettings = AppsSettings(),
    /** `[network]`: the hosts allowed over plain HTTP besides those of entered URLs (D9, D52). */
    val network: NetworkSettings = NetworkSettings(),
    /** The first-run flow was finished or skipped; it does not show again (Settings can start it again). */
    val firstRunDone: Boolean = false,
) {
    fun feature(f: Feature): FeatureSettings = features[f] ?: FeatureSettings()

    /** Both switches are needed: the master switch and the feature's own Even-cloud toggle. */
    fun mayUseEvenCloud(f: Feature): Boolean = evenCloud && f.evenCloudCapable && feature(f).evenCloud

    fun endpoint(kind: EndpointKind): Endpoint = endpoints[kind] ?: Endpoint(kind)

    /** Per-feature toggles are kept while the master switch is off, for when it comes back on. */
    fun withEvenCloud(on: Boolean): AppSettings = copy(evenCloud = on).normalized()

    fun withFeature(f: Feature, change: (FeatureSettings) -> FeatureSettings): AppSettings =
        copy(features = features + (f to change(feature(f)))).normalized()

    /**
     * Moves every widget off an Even-cloud provider once the dashboard may no longer use Even cloud, so
     * nothing is left pointing at a provider that is now hidden.
     */
    fun normalized(): AppSettings =
        if (mayUseEvenCloud(Feature.Dashboard)) this else copy(dashboard = dashboard.withoutEvenCloud())
}

data class FeatureSettings(val enabled: Boolean = true, val evenCloud: Boolean = false)

/**
 * One per native glasses app plus firmware updates; [evenCloudCapable] marks those Even's cloud can serve, and
 * [cloudUse] says what such a feature would send there (shown next to its Even-cloud toggle).
 */
enum class Feature(val label: String, val evenCloudCapable: Boolean, val cloudUse: String? = null) {
    EvenAi("Even AI", true, "Your voice and questions go to Even's assistant"),
    Conversate("Conversate", true, "Conversation audio goes to Even for captions and cues"),
    Translate("Translate", true, "Speech goes to Even for translation"),
    Transcribe("Transcribe", true, "Speech goes to Even for transcription"),
    Brief("Live brief (experiment)", false),
    Navigate("Navigate", false),
    Teleprompt("Teleprompt", false),
    QuickList("QuickList", false),
    Notes("Notes", false),
    Terminal("Terminal", false),
    Dashboard("Dashboard", true, "Your location and watch lists go to Even for weather, news and stocks"),
    Notifications("Notifications", false),
    Firmware("Firmware updates", true, "The glasses' and ring's model and versions go to Even for update checks"),
}

data class NotificationSettings(
    /** Master switch: off sends an empty allow-list to the glasses. */
    val enabled: Boolean = true,
    val apps: List<NotificationApp> = emptyList(),
    /** D57: every app is forwarded, not only the allowed ones (off by default; [apps] is kept for when it goes off). */
    val forwardAll: Boolean = false,
) {
    /** What the glasses get: every app disabled while the master switch is off. */
    fun effectiveApps(): List<NotificationApp> = if (enabled) apps else apps.map { it.copy(enabled = false) }

    /** Whether a notification from [appId] goes to the glasses (the phone-side filter). */
    fun forwards(appId: String): Boolean = enabled && (forwardAll || apps.any { it.appId == appId && it.enabled })
}
