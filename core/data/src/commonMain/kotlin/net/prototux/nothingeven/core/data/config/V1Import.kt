package net.prototux.nothingeven.core.data.config

import com.akuleshov7.ktoml.Toml
import com.akuleshov7.ktoml.TomlInputConfig
import kotlin.math.roundToInt
import kotlin.time.Instant
import net.prototux.nothingeven.core.data.SecretKeys
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.Pairing
import net.prototux.nothingeven.core.device.PairingStore
import net.prototux.nothingeven.core.link.BdAddr

/**
 * An evenapp v1 `config.toml`, translated: [config] holds the sections this app uses (display, weather, news,
 * stocks, calendar, dashboard, notifications, llm, stt, translate, lapin, even_ai), [secrets] the keys v1 kept
 * in plain text, [lenses] and [ring] the v1 addresses. [notes] says what was moved or left behind.
 */
data class V1Import(
    val config: AppConfig,
    val secrets: Map<String, String>,
    val lenses: Map<Lens, BdAddr>,
    val ring: BdAddr?,
    val notes: List<String>,
) {
    sealed interface Parse {
        data class Ok(val imported: V1Import) : Parse
        data class Failed(val problem: ConfigProblem) : Parse
    }

    /** Rules the imported values break; [applyTo] refuses to save them. */
    val problems: List<String> get() = config.problems()

    /**
     * Saves the imported sections (keeping the current sections v1 did not have or that are not imported),
     * then the secrets, then the pairing when v1 had both lens addresses. Secrets and pairing are written
     * only once the config is saved.
     */
    suspend fun applyTo(configs: ConfigStore, secretStore: SecretStore, pairings: PairingStore, now: Instant): ConfigUpdate {
        val result = configs.update { current ->
            config.copy(
                ui = current.ui, features = current.features, input = current.input, tts = current.tts,
                search = current.search, navigation = current.navigation, evenCloud = current.evenCloud,
                network = current.network, providers = current.providers,
                // Not imported from v1 (P5 sections: NothingEven's own, or v1's keys left behind, see [notes]).
                terminal = current.terminal, conversate = current.conversate, quicklist = current.quicklist,
                notes = current.notes, translation = current.translation, transcribe = current.transcribe,
                teleprompter = current.teleprompter,
                stocks = config.stocks.copy(proxyUrl = current.stocks.proxyUrl),
                // v1 had four [even_ai] keys we read; the others are NothingEven's own and stay as they are.
                evenAi = current.evenAi.copy(
                    backend = config.evenAi.backend,
                    lapinFallback = config.evenAi.lapinFallback,
                    saveHistory = config.evenAi.saveHistory,
                    heyEven = config.evenAi.heyEven,
                ),
            )
        }
        if (result !is ConfigUpdate.Saved) return result
        secrets.forEach { (key, value) -> secretStore.put(key, value) }
        if (lenses.size == Lens.entries.size) pairings.save(Pairing(GlassesModel.G2, lenses, ring, now))
        return result
    }

    companion object {
        private val toml = Toml(inputConfig = TomlInputConfig(ignoreUnknownNames = true))
        private val IMPORTED = setOf(
            "glasses", "ring", "display", "g2", "weather", "news", "stocks", "calendar", "dashboard", "notifications",
            "llm", "stt", "translate", "lapin", "even_ai",
        )
        private val TABLE_HEADER = Regex("""^\s*\[\s*([A-Za-z0-9_-]+)\s*[\].]""")

        fun parse(text: String): Parse {
            if (text.isBlank()) return Parse.Ok(V1Import(AppConfig(), emptyMap(), emptyMap(), null, emptyList()))
            val v1 = attempt({ toml.decodeFromString(V1Config.serializer(), text) }) { e ->
                return Parse.Failed(ConfigProblem.Syntax(e.message ?: "unreadable TOML"))
            }
            val notes = mutableListOf<String>()
            val skipped = text.lineSequence().mapNotNull { TABLE_HEADER.find(it)?.groupValues?.get(1) }
                .filter { it !in IMPORTED }.distinct().toList()
            if (skipped.isNotEmpty()) notes += "not imported (later phases): ${skipped.joinToString { "[$it]" }}"
            val secrets = buildMap {
                fun secret(key: String, value: String) {
                    if (value.isEmpty()) return
                    put(key, value)
                    notes += "$key moved to the secret store"
                }
                secret(SecretKeys.WEATHER_API_KEY, v1.weather.apiKey)
                secret(SecretKeys.LLM_API_KEY, v1.llm.apiKey)
                secret(SecretKeys.STT_API_KEY, v1.stt.apiKey)
                secret(SecretKeys.TRANSLATE_API_KEY, v1.translate.apiKey)
            }
            if (v1.lapin.url.isNotEmpty()) {
                notes += "lapin: the device identity (${v1.lapin.identityFile.ifEmpty { "lapin.json" }}) is not imported; the app registers again"
            }
            val lenses = buildMap {
                address(v1.glasses.leftAddress, "glasses.left_address", notes)?.let { put(Lens.Left, it) }
                address(v1.glasses.rightAddress, "glasses.right_address", notes)?.let { put(Lens.Right, it) }
            }
            val ring = address(v1.ring.address, "ring.address", notes)
            return Parse.Ok(V1Import(v1.toAppConfig(), secrets, lenses, ring, notes))
        }

        private fun address(text: String, key: String, notes: MutableList<String>): BdAddr? {
            if (text.isBlank()) return null
            return BdAddr.parse(text) ?: null.also { notes += "$key '$text' is not a Bluetooth address, dropped" }
        }
    }
}

private fun V1Config.toAppConfig(): AppConfig {
    val d = display ?: g2 ?: V1Display()
    val n = notifications
    return AppConfig(
        display = DisplayConfig(
            brightness = d.brightness.unlessUnset(),
            autoBrightness = d.autoBrightness,
            headUp = d.headUp ?: d.headup,
            headUpAngle = d.headUpAngle.unlessUnset() ?: d.headupAngle.unlessUnset(),
            hudHeight = d.hudHeight.unlessUnset(),
            hudDepth = d.hudDepth.unlessUnset(),
            applyOnConnect = d.applyOnConnect,
        ),
        // v1 knew only OpenWeatherMap; its default URL becomes "the provider's own server".
        weather = with(weather) {
            WeatherConfig(baseUrl.takeUnless { it == V1_WEATHER_URL }.orEmpty(), city, lat, lon, units, lang, provider = "openweathermap")
        },
        news = news,
        stocks = with(stocks) { StocksConfig(symbols, provider, customUrl, customPricePath, customChangePath) },
        calendar = calendar,
        dashboard = with(dashboard) {
            DashboardConfig(refreshS.roundToInt(), calendarRefreshS.roundToInt(), clock24h, celsius, nativeWidgets, clearOnConnect)
        },
        notifications = NotificationsConfig(
            enabled = n.enabled,
            autoDisplay = n.autoDisplay,
            displaySeconds = n.displaySeconds,
            doNotDisturb = n.doNotDisturb ?: n.dnd ?: false,
            allowedApps = n.apps.mapNotNull { it.firstOrNull()?.takeIf(String::isNotBlank) },
            linuxDbus = n.linuxDbus,
            appNames = n.apps.filter { it.size >= 2 && it[0].isNotBlank() }.map { (id, name) -> "$id=$name" },
        ),
        llm = llm.toEndpoint(),
        stt = stt.toEndpoint(),
        translate = translate.toEndpoint(),
        lapin = with(lapin) { LapinConfig(url, name, playReplies, tools) },
        evenAi = EvenAiConfig(
            backend = evenAi.backend.fromV1Backend(),
            lapinFallback = if (evenAi.lapinFallback == "fail") "fail" else "pipeline",
            saveHistory = evenAi.saveHistory,
            heyEven = evenAi.heyEven,
        ),
    )
}

private fun V1Endpoint.toEndpoint() = EndpointConfig(baseUrl, model)

/** Unknown names are kept so validation reports them instead of silently changing the backend. */
private fun String.fromV1Backend(): String = if (this == "local") "pipeline" else this

private const val V1_WEATHER_URL = "https://api.openweathermap.org/data/2.5"

private fun Int.unlessUnset(): Int? = takeIf { it >= 0 }
