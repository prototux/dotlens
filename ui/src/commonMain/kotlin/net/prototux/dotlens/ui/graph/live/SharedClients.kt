package net.prototux.nothingeven.ui.graph.live

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory
import kotlin.jvm.Synchronized

/**
 * One client per caller, reused across provider rebuilds and closed with the graph (providers keep the client
 * they were built with and have no close of their own). Only for callers that pass no [configure] block.
 */
class SharedClients(private val inner: HttpFactory) : HttpFactory, AutoCloseable {
    private val clients = mutableMapOf<FeatureId, HttpClient>()

    @Synchronized
    override fun client(feature: FeatureId, configure: HttpClientConfig<*>.() -> Unit): HttpClient =
        clients.getOrPut(feature) { inner.client(feature, configure) }

    @Synchronized
    override fun close() {
        clients.values.forEach { it.close() }
        clients.clear()
    }
}
