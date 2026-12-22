package net.prototux.dotlens.core.providers.http

import io.ktor.http.Url

/** Whether both URLs name the same scheme, host and port: only then may a login for one be sent to the other. */
internal fun sameOrigin(a: String, b: String): Boolean = try {
    val x = Url(a)
    val y = Url(b)
    x.protocol == y.protocol && x.host.equals(y.host, ignoreCase = true) && x.port == y.port
} catch (e: Exception) { // URLParserException: a text that is not a URL has no origin
    false
}
