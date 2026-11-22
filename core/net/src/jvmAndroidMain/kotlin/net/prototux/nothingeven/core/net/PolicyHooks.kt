package net.prototux.nothingeven.core.net

import java.net.InetAddress
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.Response

/** Refuses a request before OkHttp resolves or connects (scheme-aware: also the cleartext rule). */
internal class PolicyInterceptor(private val policy: NetPolicy, private val feature: FeatureId) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val url = chain.request().url
        val verdict = policy.decide(url.host, feature, secure = url.isHttps)
        if (verdict != Verdict.Allow) throw NetBlockedException(url.host, feature, verdict)
        return chain.proceed(chain.request())
    }
}

/** Refuses to resolve a blocked name. OkHttp never calls [Dns] for IP literals; the interceptor covers those. */
internal class PolicyDns(
    private val policy: NetPolicy,
    private val feature: FeatureId,
    private val resolver: Dns,
) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val verdict = policy.decide(hostname, feature)
        if (verdict != Verdict.Allow) throw NetBlockedException(hostname, feature, verdict)
        return resolver.lookup(hostname)
    }
}

/**
 * The PTR name of [ipLiteral] through the system resolver, or null. Blocking; [NetPolicy] calls it only
 * for IP-literal hosts. `getByName` on a literal does no lookup; `canonicalHostName` does the PTR query
 * (and returns the literal itself when there is no name).
 */
fun systemReverseLookup(ipLiteral: String): String? =
    InetAddress.getByName(ipLiteral).canonicalHostName.takeUnless { it == ipLiteral }
