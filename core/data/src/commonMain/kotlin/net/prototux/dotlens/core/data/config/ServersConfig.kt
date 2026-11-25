package net.prototux.nothingeven.core.data.config

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The web search server (decision D31): [provider] `searxng` ([baseUrl], v1's key) or `openserp` ([openserpUrl],
 * [openserpEngine]). Schema 2 files wrote this section as an endpoint (`base_url`, `model`): their `base_url`
 * keeps meaning SearXNG and the unused `model` is ignored on read, so no migration step is needed.
 */
@Serializable
data class SearchConfig(
    val provider: String = "searxng",
    @SerialName("base_url") val baseUrl: String = "",
    @SerialName("openserp_url") val openserpUrl: String = "",
    /** One of OpenSERP's engine endpoints (`google`, `duckduckgo`, `mega`...). */
    @SerialName("openserp_engine") val openserpEngine: String = "google",
) {
    companion object {
        val PROVIDERS = setOf("searxng", "openserp")
    }
}

/**
 * The coding-agent server of the glasses' Terminal app (decision D34): Even's even-terminal. [url] is its root
 * (`http://192.168.1.20:3456`) without the pairing URL's `?token=`: the token is a secret and lives in the
 * SecretStore only. [defaultProvider] is the agent offered first (`claude`, `claude-sync`, `codex`).
 */
@Serializable
data class TerminalConfig(
    val url: String = "",
    @SerialName("default_provider") val defaultProvider: String = "claude",
    /** The server's display name from the pairing URL (`name=`); shown on the phone only. */
    val name: String = "",
) {
    companion object {
        val PROVIDERS = setOf("claude", "claude-sync", "codex")
    }
}

/** Problems of `[search]`, `[terminal]` and the `[stocks]` proxy, in [problems]' format. */
internal fun serverProblems(c: AppConfig): List<String> = buildList {
    if (c.search.provider !in SearchConfig.PROVIDERS) add("search.provider: '${c.search.provider}' is not one of ${SearchConfig.PROVIDERS}")
    url(c.search.openserpUrl, "search.openserp_url")?.let(::add)
    // A pasted pairing URL would put the bearer token into config.toml; the message must not repeat it.
    if ("token=" in c.terminal.url) {
        add("terminal.url: remove the ?token=...; the token belongs in the secret store")
    } else {
        url(c.terminal.url, "terminal.url")?.let(::add)
    }
    if (c.terminal.defaultProvider !in TerminalConfig.PROVIDERS) {
        add("terminal.default_provider: '${c.terminal.defaultProvider}' is not one of ${TerminalConfig.PROVIDERS}")
    }
    url(c.stocks.proxyUrl, "stocks.proxy_url")?.let(::add)
}

private fun url(value: String, key: String): String? =
    if (value.isEmpty() || value.startsWith("http://") || value.startsWith("https://")) null else "$key: '$value' is not an http(s) URL"
