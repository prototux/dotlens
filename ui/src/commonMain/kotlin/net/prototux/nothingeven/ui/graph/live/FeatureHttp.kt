package net.prototux.nothingeven.ui.graph.live

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory

/**
 * Opens every client on behalf of [feature], whatever id the caller passes. Providers name their clients after
 * themselves (`provider:weather/open_meteo`), but the Even-cloud toggles are per feature (PLAN §2.4): without
 * this the policy would compare a provider id with the feature ids of `[even_cloud] features`, which never
 * match, and an Even-cloud provider the user allowed would always be blocked.
 */
class FeatureHttp(private val feature: FeatureId, private val inner: HttpFactory) : HttpFactory {
    override fun client(feature: FeatureId, configure: HttpClientConfig<*>.() -> Unit): HttpClient =
        inner.client(this.feature, configure)
}
