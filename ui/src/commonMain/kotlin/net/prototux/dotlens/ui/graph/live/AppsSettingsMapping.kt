package net.prototux.dotlens.ui.graph.live

import net.prototux.dotlens.core.data.config.AppConfig
import net.prototux.dotlens.core.providers.nav.RouterProvider
import net.prototux.dotlens.core.providers.settings.SettingValue
import net.prototux.dotlens.core.providers.caldav.CalDavAccount as CalDavAccountKind
import net.prototux.dotlens.ui.model.AppsSettings
import net.prototux.dotlens.ui.model.CalDavAccount
import net.prototux.dotlens.ui.model.ConversateSettings
import net.prototux.dotlens.ui.model.DecisionBackendId
import net.prototux.dotlens.ui.model.NavSource
import net.prototux.dotlens.ui.model.NavigateSettings
import net.prototux.dotlens.ui.model.NotesBackendId
import net.prototux.dotlens.ui.model.NotesSettings
import net.prototux.dotlens.ui.model.ProviderRef
import net.prototux.dotlens.ui.model.QuickListBackendId
import net.prototux.dotlens.ui.model.QuickListSettings
import net.prototux.dotlens.ui.model.RouterId
import net.prototux.dotlens.ui.model.TaskProviderApp
import net.prototux.dotlens.ui.model.TelepromptMode
import net.prototux.dotlens.ui.model.TelepromptSettings
import net.prototux.dotlens.ui.model.TranscribeSettings
import net.prototux.dotlens.ui.model.TranslateSettings
import net.prototux.dotlens.ui.model.TravelProfile
import net.prototux.dotlens.ui.model.fromConfig
import net.prototux.dotlens.ui.model.BriefSettings

// The Apps screen's settings <-> config.toml (D25). Each section is copied, so keys the screens do not show
// (`[conversate] refractory_s`, `[navigation] gpsd_host`, ...) are kept. A value the UI does not know (a
// hand-edited `teleprompter.mode`) shows as the default and is saved as the default, as in the other mappings.
//
// Servers and accounts are providers since schema 3 (D44): the Navigate router and tiles, and the CalDAV account's
// user name, are read from and written to `[providers]`; a value is written only when the screen changed it, so an
// edit made on the Providers screen in the same save wins. The screens' copies go once they link to Providers.

internal fun AppConfig.appsSettings(): AppsSettings = AppsSettings(
    conversate = ConversateSettings(
        decision = fromConfig(conversate.decisionModel, DecisionBackendId.Rules),
        insights = conversate.insights,
        actionItemsToQuickList = conversate.actionItemsToQuickList,
        cueSeconds = conversate.cueSeconds,
        maxCuesPerMinute = conversate.maxCuesPerMin,
        minWords = conversate.minWords,
    ),
    translate = TranslateSettings(translation.sourceLang, translation.targetLang, translation.showOriginal),
    transcribe = TranscribeSettings(transcribe.language, transcribe.saveToNotes),
    brief = BriefSettings(brief.language, brief.updateIntervalS, brief.saveToNotes),
    teleprompt = TelepromptSettings(fromConfig(teleprompter.mode, TelepromptMode.Manual), teleprompter.wpm),
    navigate = NavigateSettings(
        source = fromConfig(navigation.app, NavSource.Own),
        router = fromConfig(routerId(), RouterId.Osrm),
        routerUrl = routerUrl(),
        profile = fromConfig(navigation.profile, TravelProfile.Walk),
        tileUrl = providerText(TILES_REF, "url"),
    ),
    quickList = QuickListSettings(
        backend = fromConfig(quicklist.backend, QuickListBackendId.Local),
        account = CalDavAccount(quicklist.caldavUrl, accountUser(quicklist.caldavAccount)),
        taskApp = fromConfig(quicklist.androidProvider, TaskProviderApp.Auto),
    ),
    notes = NotesSettings(
        backend = fromConfig(notes.backend, NotesBackendId.Local),
        folder = notes.folder,
        account = CalDavAccount(notes.caldavUrl, accountUser(notes.caldavAccount)),
    ),
)

/** [a] written over [this]; [was] is the config before this save (the provider values change only where [a] does). */
internal fun AppConfig.withApps(a: AppsSettings, was: AppConfig = this): AppConfig = withAppSections(a)
    .withAppServers(a.navigate, was.appsSettings().navigate)
    .withAccountUser(quicklist.caldavAccount, a.quickList.account, was.appsSettings().quickList.account)
    .withAccountUser(notes.caldavAccount, a.notes.account, was.appsSettings().notes.account)

private fun AppConfig.withAppSections(a: AppsSettings): AppConfig = copy(
    conversate = conversate.copy(
        decisionModel = a.conversate.decision.config,
        insights = a.conversate.insights,
        actionItemsToQuickList = a.conversate.actionItemsToQuickList,
        cueSeconds = a.conversate.cueSeconds,
        maxCuesPerMin = a.conversate.maxCuesPerMinute,
        minWords = a.conversate.minWords,
    ),
    translation = translation.copy(
        sourceLang = a.translate.sourceLanguage,
        targetLang = a.translate.targetLanguage,
        showOriginal = a.translate.showOriginal,
    ),
    brief = brief.copy(language = a.brief.language, updateIntervalS = a.brief.intervalSeconds, saveToNotes = a.brief.saveToNotes),
    transcribe = transcribe.copy(language = a.transcribe.language, saveToNotes = a.transcribe.saveToNotes),
    teleprompter = teleprompter.copy(mode = a.teleprompt.mode.config, wpm = a.teleprompt.wordsPerMinute),
    navigation = navigation.copy(app = a.navigate.source.config, profile = a.navigate.profile.config),
    quicklist = quicklist.copy(
        backend = a.quickList.backend.config,
        caldavUrl = a.quickList.account.url,
        androidProvider = a.quickList.taskApp.config,
    ),
    notes = notes.copy(
        backend = a.notes.backend.config,
        folder = a.notes.folder,
        caldavUrl = a.notes.account.url,
    ),
)

private fun AppConfig.providerText(ref: ProviderRef, key: String): String = (providerValue(ref, key) as? SettingValue.Text)?.value.orEmpty()

private fun AppConfig.routerUrl(): String = providerText(ProviderRef(RouterProvider.name, routerId()), "base_url")

private fun accountRef(id: String) = ProviderRef(CalDavAccountKind.name, id.ifBlank { CalDavAccountKind.DEFAULT_ID })

private fun AppConfig.accountUser(id: String): String = providerText(accountRef(id), "username")

/** The router pick, its URL and the tile server, each only when the screen changed it. */
private fun AppConfig.withAppServers(n: NavigateSettings, before: NavigateSettings): AppConfig {
    var c = this
    if (n.router != before.router) c = c.withProviderPick(RouterProvider.name, n.router.config)
    if (n.routerUrl != before.routerUrl || n.router != before.router) {
        c = c.withProviderValue(ProviderRef(RouterProvider.name, n.router.config), "base_url", SettingValue.Text(n.routerUrl.trim()))
    }
    if (n.tileUrl != before.tileUrl) c = c.withProviderValue(TILES_REF, "url", SettingValue.Text(n.tileUrl.trim()))
    return c
}

/**
 * An app screen's CalDAV user name goes to the account the app signs in with ([id]); an account made this way
 * takes the app's collection URL as its own, as the schema-3 migration does.
 */
private fun AppConfig.withAccountUser(id: String, account: CalDavAccount, before: CalDavAccount): AppConfig {
    if (account.username == before.username) return this
    val ref = accountRef(id)
    val c = withProviderValue(ref, "username", SettingValue.Text(account.username.trim()))
    return if (c.providerText(ref, "url").isEmpty() && account.url.isNotBlank()) c.withProviderValue(ref, "url", SettingValue.Text(account.url.trim())) else c
}
