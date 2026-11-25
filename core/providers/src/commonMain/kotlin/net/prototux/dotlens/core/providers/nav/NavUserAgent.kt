package net.prototux.nothingeven.core.providers.nav

import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.defaultRequest
import io.ktor.http.HttpHeaders

/**
 * The OSM Foundation's Nominatim and tile policies both require an identifying User-Agent; self-hosted
 * servers do not care, so every Navigate client sends it. The policies also ask for a contact: the user adds one
 * through each Navigate provider's `user_agent` field (the project has no public URL to put here yet).
 */
object NavUserAgent {
    const val DEFAULT = "NothingEven/0.1 (self-hosted Even G2 companion)"

    fun install(config: HttpClientConfig<*>, userAgent: String) {
        val ua = userAgent.trim().ifEmpty { DEFAULT }
        config.defaultRequest { headers.append(HttpHeaders.UserAgent, ua) }
    }
}
