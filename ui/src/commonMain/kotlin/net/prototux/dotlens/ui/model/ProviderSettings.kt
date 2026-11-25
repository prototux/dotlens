package net.prototux.nothingeven.ui.model

import net.prototux.nothingeven.core.providers.settings.SettingValue

/** One provider implementation: its kind's `ProviderKind.name` and its factory id (`[providers.<kind>.<id>]`). */
data class ProviderRef(val kind: String, val id: String)

/** A secret field of one provider; the value itself only ever lives in the SecretStore. */
data class SecretRef(val provider: ProviderRef, val key: String)

/**
 * The Providers screen's choices. [values] never holds a secret field: those go to the SecretStore and only
 * their presence is known here. Values of providers that are not selected are kept for when they come back.
 */
data class ProviderSettings(
    /** Kind name to factory id, for kinds the Providers screen picks (dashboard kinds pick on the Dashboard). */
    val selected: Map<String, String> = emptyMap(),
    val values: Map<ProviderRef, Map<String, SettingValue>> = emptyMap(),
) {
    fun values(ref: ProviderRef): Map<String, SettingValue> = values[ref].orEmpty()

    fun withValues(ref: ProviderRef, v: Map<String, SettingValue>): ProviderSettings =
        copy(values = if (v.isEmpty()) values - ref else values + (ref to v))

    fun withSelected(kind: String, id: String): ProviderSettings = copy(selected = selected + (kind to id))

    /** Every URL the user typed into a provider field, for the cleartext allow-list (D9) and its warning. */
    fun urls(): List<String> = values.values.flatMap { fields ->
        fields.values.flatMap {
            when (it) {
                is SettingValue.Text -> listOf(it.value)
                is SettingValue.TextList -> it.values
                else -> emptyList()
            }
        }
    }.filter { EndpointUrl.problem(it) == null }
}

/**
 * Every URL the user entered anywhere in the settings. The net policy's cleartext hosts (D9 "user-listed
 * hosts") come from the `http://` and `ws://` ones among these.
 */
fun AppSettings.userUrls(): List<String> =
    endpoints.values.map { it.url } + providers.urls() + listOf(evenAi.searchEngineUrl).filter { it.isNotBlank() } + apps.urls()

/** The D9 warning for an unencrypted URL, or null for TLS and non-URLs. */
fun cleartextWarning(url: String): String? {
    val u = url.trim()
    val scheme = listOf("http://", "ws://").firstOrNull { u.startsWith(it, ignoreCase = true) } ?: return null
    val host = u.substring(scheme.length).substringBefore('/').substringBefore('?').substringAfterLast('@')
    if (host.isEmpty()) return null
    return "Unencrypted: anyone on the network path to $host can read this traffic. Allowed only because you entered it."
}

/**
 * Provider fields the Dashboard screen owns (weather location, stock symbols), by kind name: the provider
 * forms hide them and [ownedValues] supplies them. Several keys mean the same thing in different providers.
 */
object DashboardOwned {
    private val WEATHER = setOf("latitude", "lat", "longitude", "lon", "location_name", "city")
    private val STOCKS = setOf("symbols")

    fun keys(kind: String): Set<String> = when (kind) {
        WidgetKind.Weather.providerKindName -> WEATHER
        WidgetKind.Stocks.providerKindName -> STOCKS
        else -> emptySet()
    }

    /** Unknown keys are ignored by `SettingsSchema.resolve`, so every alias can be supplied. `city` is not: lat/lon win. */
    fun ownedValues(kind: String, d: DashboardSettings): Map<String, SettingValue> = when (kind) {
        WidgetKind.Weather.providerKindName -> d.weather?.let { w ->
            buildMap {
                put("latitude", SettingValue.Real(w.latitude))
                put("lat", SettingValue.Real(w.latitude))
                put("longitude", SettingValue.Real(w.longitude))
                put("lon", SettingValue.Real(w.longitude))
                if (w.name.isNotBlank()) put("location_name", SettingValue.Text(w.name))
            }
        }.orEmpty()
        WidgetKind.Stocks.providerKindName ->
            if (d.stockSymbols.isEmpty()) emptyMap() else mapOf("symbols" to SettingValue.TextList(d.stockSymbols))
        else -> emptyMap()
    }
}

/** What a provider is built from, secrets aside: the form's saved values plus the fields the Dashboard owns. */
fun AppSettings.providerValues(ref: ProviderRef): Map<String, SettingValue> =
    providers.values(ref) + DashboardOwned.ownedValues(ref.kind, dashboard)
