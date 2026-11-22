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
 * An evenapp v1 `config.toml`, translated: [config] holds the sections P2 uses (display, weather, news,
 * stocks, calendar, dashboard, notifications), [secrets] the keys v1 kept in plain text, [lenses] and
 * [ring] the v1 addresses. [notes] says what was moved or left behind.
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
     * Saves the imported sections (keeping the current `[even_cloud]` and `[network]`, which v1 did not
     * have), then the secrets, then the pairing when v1 had both lens addresses. Secrets and pairing are
     * written only once the config is saved.
     */
    suspend fun applyTo(configs: ConfigStore, secretStore: SecretStore, pairings: PairingStore, now: Instant): ConfigUpdate {
        val result = configs.update { current -> config.copy(evenCloud = current.evenCloud, network = current.network) }
        if (result !is ConfigUpdate.Saved) return result
        secrets.forEach { (key, value) -> secretStore.put(key, value) }
        if (lenses.size == Lens.entries.size) pairings.save(Pairing(GlassesModel.G2, lenses, ring, now))
        return result
    }

    companion object {
        private val toml = Toml(inputConfig = TomlInputConfig(ignoreUnknownNames = true))
        private val IMPORTED = setOf("glasses", "ring", "display", "g2", "weather", "news", "stocks", "calendar", "dashboard", "notifications")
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
                if (v1.weather.apiKey.isNotEmpty()) {
                    put(SecretKeys.WEATHER_API_KEY, v1.weather.apiKey)
                    notes += "weather.api_key moved to the secret store"
                }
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
        weather = with(weather) { WeatherConfig(baseUrl, city, lat, lon, units, lang) },
        news = news,
        stocks = stocks,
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
        ),
    )
}

private fun Int.unlessUnset(): Int? = takeIf { it >= 0 }
