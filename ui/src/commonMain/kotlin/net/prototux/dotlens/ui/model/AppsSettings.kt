package net.prototux.dotlens.ui.model

/**
 * The P5 native apps' settings as the screens edit them (persisted in config.toml, D25). Servers that are
 * providers (Laya, Jev, even-terminal, search, stocks proxy) are in [ProviderSettings] instead. Secrets are never
 * here: CalDAV passwords go through `NativeApps.secrets`, provider keys through `ProviderConfig`.
 */
data class AppsSettings(
    val conversate: ConversateSettings = ConversateSettings(),
    val translate: TranslateSettings = TranslateSettings(),
    val transcribe: TranscribeSettings = TranscribeSettings(),
    val brief: BriefSettings = BriefSettings(),
    val teleprompt: TelepromptSettings = TelepromptSettings(),
    val navigate: NavigateSettings = NavigateSettings(),
    val quickList: QuickListSettings = QuickListSettings(),
    val notes: NotesSettings = NotesSettings(),
) {
    /** Every URL entered on the apps' screens, for the cleartext allow-list (D9). */
    fun urls(): List<String> =
        listOf(navigate.routerUrl, navigate.tileUrl, quickList.account.url, notes.account.url).filter { it.isNotBlank() }
}

/** A value the config names with a fixed string (kept stable even if the enum is renamed). */
interface ConfigValue {
    val config: String
}

/** The entry of [E] stored as [value], else [fallback] (an unknown or hand-edited value). */
inline fun <reified E> fromConfig(value: String, fallback: E): E where E : Enum<E>, E : ConfigValue =
    enumValues<E>().firstOrNull { it.config == value } ?: fallback

/** Blank, or an http(s) URL; null when fine. */
fun optionalHttpUrlProblem(url: String, what: String): String? {
    val u = url.trim()
    if (u.isEmpty()) return null
    if (!u.startsWith("http://", ignoreCase = true) && !u.startsWith("https://", ignoreCase = true)) {
        return "$what must start with http:// or https://"
    }
    return EndpointUrl.problem(u)
}
