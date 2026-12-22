package net.prototux.dotlens.ui.graph.live

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import net.prototux.dotlens.core.data.config.AppConfig
import net.prototux.dotlens.core.device.DoubleTapAction
import net.prototux.dotlens.core.features.FeatureConfigSource
import net.prototux.dotlens.core.features.conversate.ConversateFeature
import net.prototux.dotlens.core.features.dashboard.DashboardFeature
import net.prototux.dotlens.core.features.evenai.EvenAiConfigs
import net.prototux.dotlens.core.features.evenai.EvenAiFeature
import net.prototux.dotlens.core.features.input.InputFeature
import net.prototux.dotlens.core.features.navigate.NavigateFeature
import net.prototux.dotlens.core.features.notes.QuickNotesFeature
import net.prototux.dotlens.core.features.notifications.NotificationsFeature
import net.prototux.dotlens.core.features.notes.NotesFeature
import net.prototux.dotlens.core.features.quicklist.QuickListFeature
import net.prototux.dotlens.core.features.settings.SettingsFeature
import net.prototux.dotlens.core.features.teleprompt.TeleprompterFeature
import net.prototux.dotlens.core.features.transcribe.TranscribeFeature
import net.prototux.dotlens.core.features.translate.TranslateConfigs
import net.prototux.dotlens.core.features.translate.TranslateFeature
import net.prototux.dotlens.core.net.FeatureId
import net.prototux.dotlens.core.net.NetSettings
import net.prototux.dotlens.core.providers.settings.SettingValue
import net.prototux.dotlens.ui.model.Cleartext
import net.prototux.dotlens.ui.model.Feature
import net.prototux.dotlens.ui.model.WidgetKind
import net.prototux.dotlens.core.features.Feature as RunnableFeature
import net.prototux.dotlens.core.features.brief.BriefFeature

/**
 * The features read config.toml (decision D25) through [config]. Keys the config does not set are left out, so
 * the schema default applies, or, for the glasses' settings, the glasses keep their own value.
 */
class SettingsFeatureConfig(private val config: StateFlow<AppConfig>) : FeatureConfigSource {
    override fun settings(id: FeatureId): Flow<Map<String, SettingValue>> =
        config.map { featureValues(it, id) }.distinctUntilChanged()
}

internal fun featureValues(c: AppConfig, id: FeatureId): Map<String, SettingValue> = when (id) {
    NotificationsFeature.ID -> mapOf(
        RunnableFeature.ENABLED to SettingValue.Flag(c.enabled(id) && c.notifications.enabled),
        "apps" to SettingValue.Pairs(c.notifications.allowedApps.map { it to (c.appName(it) ?: it) }),
        "forward_all" to SettingValue.Flag(c.notifications.forwardAll),
        "auto_display" to SettingValue.Flag(c.notifications.autoDisplay),
        // The feature's range; the config allows more, which would disable the feature.
        "display_seconds" to SettingValue.Integer(c.notifications.displaySeconds.coerceIn(1, MAX_DISPLAY_S).toLong()),
        "do_not_disturb" to SettingValue.Flag(c.notifications.doNotDisturb),
    )
    DashboardFeature.ID -> mapOf(
        RunnableFeature.ENABLED to SettingValue.Flag(c.enabled(id)),
        "widgets" to SettingValue.TextList(c.dashboard.widgets - c.dashboard.disabledWidgets.toSet()),
        // The feature's ranges (DashboardConfig.schema); the config allows more, which would disable the feature.
        "refresh_s" to SettingValue.Real(c.dashboard.refreshS.coerceIn(MIN_REFRESH_S, MAX_REFRESH_S).toDouble()),
        "days_ahead" to SettingValue.Integer(c.calendar.daysAhead.coerceIn(1, MAX_DAYS_AHEAD).toLong()),
        "clear_on_connect" to SettingValue.Flag(c.dashboard.clearOnConnect),
        "layout" to SettingValue.Text(c.look().layout.name),
        "pane" to SettingValue.Text(c.look().pane.name),
        "date_order" to SettingValue.Text(c.look().date.name),
        "fahrenheit" to SettingValue.Flag(c.look().fahrenheit),
        "twelve_hours" to SettingValue.Flag(c.look().twelveHours),
    )
    SettingsFeature.ID -> glassesSettingsValues(c) + (RunnableFeature.ENABLED to SettingValue.Flag(c.enabled(id)))
    InputFeature.ID -> buildMap {
        put(RunnableFeature.ENABLED, SettingValue.Flag(c.enabled(id)))
        c.input.dominantHand?.let { put("dominant_hand", SettingValue.Text(it)) }
        c.input.shortcuts?.let { cells -> put("shortcuts", SettingValue.Pairs(cells.map { it.substringBefore('=') to it.substringAfter('=') })) }
    }
    EvenAiFeature.ID -> buildMap {
        put(RunnableFeature.ENABLED, SettingValue.Flag(c.enabled(id)))
        put(EvenAiConfigs.BACKEND, SettingValue.Text(c.evenAi.backend))
        put(EvenAiConfigs.FALLBACK, SettingValue.Text(c.evenAi.lapinFallback))
        put(EvenAiConfigs.WAKE_WORD, SettingValue.Flag(c.evenAi.heyEven))
        put(EvenAiConfigs.AUTO_EXIT_S, SettingValue.Integer(c.evenAi.autoExitS.toLong()))
        put(EvenAiConfigs.SUGGESTION_SOURCES, SettingValue.TextList(c.evenAi.suggestionSources))
        put(EvenAiConfigs.SPEAK_REPLIES, SettingValue.Flag(c.evenAi.speakReplies))
        put(EvenAiConfigs.SEARCH_ENGINE_URL, SettingValue.Text(c.evenAi.searchEngineUrl))
        c.evenAi.systemPrompt.takeIf { it.isNotBlank() }?.let { put(EvenAiConfigs.SYSTEM_PROMPT, SettingValue.Text(it)) }
    }
    // `[quicklist] native_sync` is v1's switch for the glasses' list; the feature's poll range is 30 s to a day.
    QuickListFeature.ID -> mapOf(
        RunnableFeature.ENABLED to SettingValue.Flag(c.enabled(id) && c.quicklist.nativeSync),
        "backend" to SettingValue.Text(c.quicklist.backend),
        "show_done" to SettingValue.Flag(c.quicklist.showDone),
        "poll_s" to SettingValue.Integer(c.quicklist.pollS.coerceIn(30, 86_400).toLong()),
    )
    // One switch and one back-end for both kinds of glasses.
    NotesFeature.ID, QuickNotesFeature.ID -> mapOf(
        RunnableFeature.ENABLED to SettingValue.Flag(c.enabled(NotesFeature.ID)),
        "backend" to SettingValue.Text(c.notes.backend),
    )
    NavigateFeature.ID -> navigateValues(c.navigation) + (RunnableFeature.ENABLED to SettingValue.Flag(c.enabled(id)))
    ConversateFeature.ID -> conversateValues(c.conversate) + (RunnableFeature.ENABLED to SettingValue.Flag(c.enabled(id)))
    TranslateFeature.ID -> mapOf(
        RunnableFeature.ENABLED to SettingValue.Flag(c.enabled(id)),
        // The Providers screen's translate choice (`[providers] selected`), so the two never disagree.
        TranslateConfigs.PROVIDER to SettingValue.Text(c.providerSettings().selected["translate"] ?: "llm"),
        TranslateConfigs.SOURCE to SettingValue.Text(c.translation.sourceLang),
        TranslateConfigs.TARGET to SettingValue.Text(c.translation.targetLang),
        TranslateConfigs.SHOW_ORIGINAL to SettingValue.Flag(c.translation.showOriginal),
    )
    TranscribeFeature.ID -> mapOf(
        RunnableFeature.ENABLED to SettingValue.Flag(c.enabled(id)),
        TranscribeFeature.LANGUAGE to SettingValue.Text(c.transcribe.language),
        TranscribeFeature.SAVE_TO_NOTES to SettingValue.Flag(c.transcribe.saveToNotes),
    )
    BriefFeature.ID -> mapOf(
        RunnableFeature.ENABLED to SettingValue.Flag(c.brief.enabled),
        BriefFeature.LANGUAGE to SettingValue.Text(c.brief.language),
        // The feature's range; the config allows more, which would disable the feature.
        BriefFeature.INTERVAL to SettingValue.Integer(c.brief.updateIntervalS.toLong().coerceIn(BriefFeature.MIN_INTERVAL, BriefFeature.MAX_INTERVAL)),
        BriefFeature.SAVE_TO_NOTES to SettingValue.Flag(c.brief.saveToNotes),
    )
    TeleprompterFeature.ID -> mapOf(
        RunnableFeature.ENABLED to SettingValue.Flag(c.enabled(id)),
        TeleprompterFeature.MODE to SettingValue.Text(c.teleprompter.mode),
        // The feature's range; the config allows more, which would disable the feature.
        TeleprompterFeature.WPM to SettingValue.Integer(c.teleprompter.wpm.coerceIn(MIN_WPM, MAX_WPM).toLong()),
    )
    else -> mapOf(RunnableFeature.ENABLED to SettingValue.Flag(c.enabled(id)))
}

/**
 * `[display]` for the settings feature, only with `apply_on_connect`. Automatic brightness is a plain flag in
 * the config, so it is sent only next to a level or when on: otherwise "never set" would turn it off.
 */
private fun glassesSettingsValues(c: AppConfig): Map<String, SettingValue> {
    val d = c.display
    if (!d.applyOnConnect) return emptyMap()
    return buildMap {
        d.brightness?.let { put("brightness", SettingValue.Integer(it.toLong())) }
        if (d.brightness != null || d.autoBrightness) put("auto_brightness", SettingValue.Flag(d.autoBrightness))
        d.headUp?.let { put("head_up", SettingValue.Flag(it)) }
        d.headUpAngle?.let { put("head_up_angle", SettingValue.Integer(it.toLong())) }
        d.wearDetection?.let { put("wear_detection", SettingValue.Flag(it)) }
        d.silentMode?.let { put("silent_mode", SettingValue.Flag(it)) }
        c.g1.height?.let { put("display_height", SettingValue.Integer(it.toLong())) }
        c.g1.depth?.let { put("display_depth", SettingValue.Integer(it.toLong())) }
        c.g1.doubleTap?.let { name -> DoubleTapAction.entries.firstOrNull { it.configName() == name } }?.let { put("double_tap", SettingValue.Text(it.name)) }
        c.g1.language?.let { put("language", SettingValue.Text(it)) }
    }
}

private fun AppConfig.enabled(id: FeatureId): Boolean = id.value !in features.disabled

private fun AppConfig.appName(id: String): String? =
    notifications.appNames.firstOrNull { it.substringBefore('=') == id }?.substringAfter('=')

private const val MIN_REFRESH_S = 60
private const val MAX_REFRESH_S = 86_400
private const val MAX_DISPLAY_S = 60
private const val MAX_DAYS_AHEAD = 31
private const val MIN_WPM = 30
private const val MAX_WPM = 400

/** The dashboard feature's widget key (`WidgetKind` in :core:features). */
internal val WidgetKind.featureKey: String get() = name.lowercase()

/**
 * `EvenAi` -> `even_ai`: the id of a feature in the net policy, `[features] disabled` and `[even_cloud] features`.
 * Every HTTP client opened for a feature carries this id ([FeatureHttp]), so the Even-cloud toggles match.
 */
val Feature.id: FeatureId get() = FeatureId(configName())

/**
 * What :core:net enforces: Even's cloud only for capable features with both switches on, and cleartext only to
 * `[network] cleartext_hosts` and the hosts of `http://` and `ws://` URLs the user entered (D9: user-listed hosts).
 */
fun AppConfig.netSettings(): NetSettings = NetSettings(
    evenCloud = evenCloud.enabled,
    evenCloudFeatures = if (!evenCloud.enabled) {
        emptySet()
    } else {
        Feature.entries.filter { it.evenCloudCapable && it.id.value in evenCloud.features }.mapTo(mutableSetOf()) { it.id }
    },
    offline = network.offline,
    cleartextHosts = network.cleartextHosts.mapTo(mutableSetOf()) { it.lowercase() } + userUrls().mapNotNull(::cleartextHost),
)

private fun AppConfig.userUrls(): List<String> =
    // Navigate's servers and the CalDAV accounts are in `[providers]` (providerUrls) since schema 3.
    listOf(llm.baseUrl, stt.baseUrl, tts.baseUrl, translate.baseUrl, search.baseUrl, lapin.url, weather.baseUrl, stocks.customUrl) +
        listOf(search.openserpUrl, stocks.proxyUrl, terminal.url, quicklist.caldavUrl, notes.caldavUrl) +
        news.feeds + calendar.icsUrls + evenAi.searchEngineUrl + providerUrls() + appsSettings().urls()

internal fun cleartextHost(url: String): String? = Cleartext.hostOf(url)
