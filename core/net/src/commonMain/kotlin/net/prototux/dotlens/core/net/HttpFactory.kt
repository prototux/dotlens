package net.prototux.nothingeven.core.net

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import kotlinx.io.IOException

/**
 * The only way to get an HTTP client (PLAN §2.4; an architecture test bans every other HTTP path).
 * Each client is bound to one [FeatureId] and checks every request, redirect hop and DNS lookup
 * against the [NetPolicy]. A refused request fails with [NetBlockedException] before any socket opens.
 */
interface HttpFactory {
    /** A new client; the caller owns it and closes it. [configure] runs before the policy hooks are set. */
    fun client(feature: FeatureId, configure: HttpClientConfig<*>.() -> Unit = {}): HttpClient
}

/** A request the [NetPolicy] refused; [verdict] is never [Verdict.Allow]. */
class NetBlockedException(
    val host: String,
    val feature: FeatureId,
    val verdict: Verdict,
) : IOException("$host refused for feature '$feature': $verdict")
