package net.prototux.dotlens.core.net

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.okhttp.OkHttp
import java.net.Proxy
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.OkHttpClient

/**
 * [HttpFactory] on Ktor + OkHttp (decision D3). Two hooks per client, both bound to its feature:
 * an application interceptor (first in the chain, so it runs before any DNS or socket) and a [Dns]
 * that refuses blocked names (a second layer for anything that reaches the connection stage).
 *
 * Clients share one OkHttp connection pool; that is safe because the interceptor decides before a
 * pooled connection is looked up. Each client gets its own [Dispatcher]: closing a Ktor OkHttp client shuts
 * its dispatcher's executor down, which would break every other client sharing it.
 */
class OkHttpFactory internal constructor(
    private val policy: NetPolicy,
    private val base: OkHttpClient,
    private val resolver: Dns,
) : HttpFactory {
    constructor(policy: NetPolicy) : this(policy, OkHttpClient(), Dns.SYSTEM)

    override fun client(feature: FeatureId, configure: HttpClientConfig<*>.() -> Unit): HttpClient =
        HttpClient(OkHttp) {
            configure()
            // After the caller's block, so nothing it sets can replace the hooks.
            engine {
                preconfigured = base.newBuilder().dispatcher(Dispatcher()).build()
                proxy = null
                dns = PolicyDns(policy, feature, resolver)
                config {
                    // A proxy resolves the target itself: the Dns hook would never see the name.
                    proxy(Proxy.NO_PROXY)
                    // Ktor's HttpRedirect sends each hop through the engine again, so the interceptor sees
                    // it. OkHttp's own redirects run after application interceptors and skip the Dns hook
                    // for IP literals.
                    followRedirects(false)
                    followSslRedirects(false)
                    interceptors().add(0, PolicyInterceptor(policy, feature))
                    interceptors().add(1, ResponseLimit())
                }
            }
        }
}
