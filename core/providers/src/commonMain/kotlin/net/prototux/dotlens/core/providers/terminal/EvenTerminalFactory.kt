package net.prototux.nothingeven.core.providers.terminal

import io.ktor.client.plugins.HttpTimeout
import io.ktor.http.URLParserException
import io.ktor.http.Url
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.ProviderFactory
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema
import kotlin.time.Duration.Companion.seconds

/**
 * What the server's pairing QR code holds (api doc §2): `http://<ip>:<port>?token=<token>&defaultProvider=<p>&name=<n>`,
 * a plain URL. [url] is the server root without the query; [token] goes to the SecretStore, never into config.toml.
 */
data class EvenTerminalPairing(val url: String, val token: String, val defaultProvider: String?, val name: String?) {
    override fun toString(): String = "EvenTerminalPairing($url, provider=$defaultProvider, name=$name, token=set)"

    companion object {
        /** The pasted pairing URL, or why it is not one. */
        fun parse(pasted: String): Result<EvenTerminalPairing> {
            val text = pasted.trim()
            // Ktor reads anything as a URL (a bare word becomes a path on localhost).
            if ("://" !in text) return Result.failure(IllegalArgumentException("not a URL"))
            val url = try {
                Url(text)
            } catch (e: URLParserException) {
                return Result.failure(IllegalArgumentException("not a URL"))
            }
            val scheme = url.protocol.name
            if (scheme != "http" && scheme != "https" || url.host.isEmpty()) {
                return Result.failure(IllegalArgumentException("the server address must start with http:// or https://"))
            }
            val token = url.parameters["token"]?.takeIf { it.isNotBlank() }
                ?: return Result.failure(IllegalArgumentException("the URL has no token; copy the whole URL the server printed"))
            val provider = url.parameters["defaultProvider"]?.takeIf { it in EvenTerminalConfig.PROVIDERS }
            val port = url.specifiedPort.takeIf { it != 0 && it != url.protocol.defaultPort }?.let { ":$it" }.orEmpty()
            val root = "$scheme://${url.host}$port"
            return Result.success(EvenTerminalPairing(root, token, provider, url.parameters["name"]?.takeIf { it.isNotBlank() }))
        }
    }

    /** The provider's non-secret fields this link sets; the [token] goes to the SecretStore under the `token` field. */
    fun values(): Map<String, SettingValue> = buildMap {
        put("url", SettingValue.Text(url))
        defaultProvider?.let { put("default_provider", SettingValue.Text(it)) }
        name?.let { put("name", SettingValue.Text(it)) }
    }
}

/**
 * The even-terminal server (D34, D44): URL, agent and name in `[terminal]` (the provider's typed home), the token in
 * the SecretStore. A pasted pairing link fills all of them ([EvenTerminalPairing.values]).
 */
object EvenTerminalFactory : ProviderFactory<EvenTerminalConfig, TerminalServer> {
    override val kind: ProviderKind<TerminalServer> = TerminalServer
    override val id = "even_terminal"
    override val evenCloud = false
    override val schema = SettingsSchema(
        listOf(
            SettingField("url", SettingType.Url, "Server", required = true, help = "http://192.168.1.20:3456; the token goes in its own field"),
            SettingField("token", SettingType.Secret, "Token", required = true, help = "From the pairing link (?token=...)"),
            SettingField(
                "default_provider", SettingType.Choice, "Default agent",
                default = SettingValue.Text(EvenTerminalConfig.CLAUDE), choices = EvenTerminalConfig.PROVIDERS,
            ),
            SettingField("name", SettingType.Text, "Name", help = "The server's name from the pairing link; shown on the phone only"),
            SettingField(
                "timeout", SettingType.Real, "Timeout (s)",
                default = SettingValue.Real(EvenTerminalConfig.DEFAULT_TIMEOUT.inWholeSeconds.toDouble()), range = 1.0..120.0,
            ),
        ),
    )

    /** A pasted pairing URL in the server field is reduced to its root; its token is not used from there. */
    override fun config(values: SettingValues): EvenTerminalConfig {
        val default = values.text("default_provider")
        val raw = values.text("url").trim()
        val url = EvenTerminalPairing.parse(raw).getOrNull()?.url ?: raw.substringBefore('?')
        return EvenTerminalConfig(
            url = url,
            token = values.text("token").trim(),
            providers = listOf(default) + listOf(EvenTerminalConfig.CLAUDE, EvenTerminalConfig.CODEX).filter { it != default },
            timeout = values.real("timeout").seconds,
        )
    }

    override fun create(cfg: EvenTerminalConfig, http: HttpFactory): TerminalServer =
        EvenTerminalClient(cfg, http.client(FeatureId("provider:terminal/$id")) { install(HttpTimeout) })
}
