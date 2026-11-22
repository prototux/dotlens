package net.prototux.nothingeven.ui.graph.live

import net.prototux.nothingeven.core.data.config.AppConfig
import net.prototux.nothingeven.ui.model.AppsSettings
import net.prototux.nothingeven.ui.model.CalDavAccount
import net.prototux.nothingeven.ui.model.ConversateSettings
import net.prototux.nothingeven.ui.model.DecisionBackendId
import net.prototux.nothingeven.ui.model.NavSource
import net.prototux.nothingeven.ui.model.NavigateSettings
import net.prototux.nothingeven.ui.model.NotesBackendId
import net.prototux.nothingeven.ui.model.NotesSettings
import net.prototux.nothingeven.ui.model.QuickListBackendId
import net.prototux.nothingeven.ui.model.QuickListSettings
import net.prototux.nothingeven.ui.model.RouterId
import net.prototux.nothingeven.ui.model.TaskProviderApp
import net.prototux.nothingeven.ui.model.TelepromptMode
import net.prototux.nothingeven.ui.model.TelepromptSettings
import net.prototux.nothingeven.ui.model.TranscribeSettings
import net.prototux.nothingeven.ui.model.TranslateSettings
import net.prototux.nothingeven.ui.model.TravelProfile
import net.prototux.nothingeven.ui.model.fromConfig

// The Apps screen's settings <-> config.toml (D25). Each section is copied, so keys the screens do not show
// (`[conversate] refractory_s`, `[navigation] gpsd_host`, ...) are kept. A value the UI does not know (a
// hand-edited `teleprompter.mode`) shows as the default and is saved as the default, as in the other mappings.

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
    teleprompt = TelepromptSettings(fromConfig(teleprompter.mode, TelepromptMode.Manual), teleprompter.wpm),
    navigate = NavigateSettings(
        source = fromConfig(navigation.app, NavSource.Own),
        router = fromConfig(navigation.router, RouterId.Osrm),
        routerUrl = navigation.routerUrl,
        profile = fromConfig(navigation.profile, TravelProfile.Walk),
        tileUrl = navigation.tileUrl,
    ),
    quickList = QuickListSettings(
        backend = fromConfig(quicklist.backend, QuickListBackendId.Local),
        account = CalDavAccount(quicklist.caldavUrl, quicklist.caldavUsername),
        taskApp = fromConfig(quicklist.androidProvider, TaskProviderApp.Auto),
    ),
    notes = NotesSettings(
        backend = fromConfig(notes.backend, NotesBackendId.Local),
        folder = notes.folder,
        account = CalDavAccount(notes.caldavUrl, notes.caldavUsername),
    ),
)

internal fun AppConfig.withApps(a: AppsSettings): AppConfig = copy(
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
    transcribe = transcribe.copy(language = a.transcribe.language, saveToNotes = a.transcribe.saveToNotes),
    teleprompter = teleprompter.copy(mode = a.teleprompt.mode.config, wpm = a.teleprompt.wordsPerMinute),
    navigation = navigation.copy(
        app = a.navigate.source.config,
        router = a.navigate.router.config,
        routerUrl = a.navigate.routerUrl,
        profile = a.navigate.profile.config,
        tileUrl = a.navigate.tileUrl,
    ),
    quicklist = quicklist.copy(
        backend = a.quickList.backend.config,
        caldavUrl = a.quickList.account.url,
        caldavUsername = a.quickList.account.username,
        androidProvider = a.quickList.taskApp.config,
    ),
    notes = notes.copy(
        backend = a.notes.backend.config,
        folder = a.notes.folder,
        caldavUrl = a.notes.account.url,
        caldavUsername = a.notes.account.username,
    ),
)
