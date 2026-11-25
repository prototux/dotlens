package net.prototux.nothingeven.core.providers.tasks.caldav

import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.content.TextContent
import io.ktor.http.isSuccess
import io.ktor.util.encodeBase64
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.providers.http.guarded
import net.prototux.nothingeven.core.providers.http.httpError
import net.prototux.nothingeven.core.providers.http.networkError
import net.prototux.nothingeven.core.providers.http.redact
import net.prototux.nothingeven.core.providers.news.XmlException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration

/** A CalDAV collection the user gave by URL (no principal discovery, as for the calendar provider). */
data class DavConfig(val url: String, val username: String?, val password: String?, val timeout: Duration) {
    /** Never prints the password (or a token in the URL path). */
    override fun toString(): String = "DavConfig(${redact(url)}, user=${username != null}, timeout=$timeout)"
}

/** One calendar object resource: [href] as the server names it, its [etag], its iCalendar text. */
internal data class DavResource(val href: String, val etag: String?, val data: String)

/** The outcome of a conditional write (RFC 4918 §10.4, RFC 7232 §3). */
internal sealed interface DavWrite {
    /** [etag] is null when the server did not return one (RFC 4791 §5.3.4 allows that). */
    data class Done(val etag: String?) : DavWrite

    /** 412: the resource changed (If-Match) or already exists (If-None-Match). */
    data object Changed : DavWrite

    data object Missing : DavWrite

    data class Failed(val error: ProviderError) : DavWrite
}

/**
 * The WebDAV calls the task and journal back-ends need, over plain Ktor (PLAN §3: no library): PROPFIND,
 * REPORT calendar-query, GET, conditional PUT and DELETE. Messages name [host] only (never the URL path).
 */
internal class DavClient(private val cfg: DavConfig, private val http: HttpClient) {
    val host: String = redact(cfg.url)
    private val collection = cfg.url.trimEnd('/') + "/"

    /** The collection itself; Failed when it is not a calendar taking [component]. */
    suspend fun check(component: String): ProviderResult<String> = guarded(host) {
        val r = call("PROPFIND", collection, DavXml.COLLECTION_PROPFIND, depth = "0")
        if (!r.status.isSuccess()) return@guarded r.httpError()
        val self = multistatus(r)?.firstOrNull() ?: return@guarded bad("unreadable PROPFIND answer")
        when {
            !self.calendar -> bad("not a CalDAV collection; give the URL of one task list or journal")
            self.components.isNotEmpty() && component !in self.components -> bad("this collection does not take $component")
            else -> ProviderResult.Ok(self.name ?: collection.trimEnd('/').substringAfterLast('/'))
        }
    }

    /** A CalDAV account's test: the URL answers a PROPFIND (any WebDAV resource) and accepts the login. */
    suspend fun signIn(): ProviderResult<String> = guarded(host) {
        val r = call("PROPFIND", collection, DavXml.COLLECTION_PROPFIND, depth = "0")
        if (!r.status.isSuccess()) return@guarded r.httpError()
        multistatus(r) ?: return@guarded bad("not a WebDAV server (unreadable PROPFIND answer)")
        ProviderResult.Ok("$host: signed in${cfg.username?.let { " as $it" }.orEmpty()}")
    }

    suspend fun report(component: String): ProviderResult<List<DavResource>> = guarded(host) {
        val r = call("REPORT", collection, DavXml.query(component), depth = "1")
        if (!r.status.isSuccess()) return@guarded r.httpError()
        val found = multistatus(r) ?: return@guarded bad("unreadable REPORT answer")
        ProviderResult.Ok(found.mapNotNull { res -> res.data?.let { DavResource(res.href, res.etag, it) } })
    }

    /** Null when the resource is gone (404/410). */
    suspend fun get(href: String): ProviderResult<DavResource?> = guarded(host) {
        val url = resolve(href) ?: return@guarded ProviderResult.Failed(foreign())
        val r = http.request(url) { common("GET") }
        when {
            r.status == HttpStatusCode.NotFound || r.status == HttpStatusCode.Gone -> ProviderResult.Ok(null)
            !r.status.isSuccess() -> r.httpError()
            else -> ProviderResult.Ok(DavResource(href, r.headers[HttpHeaders.ETag], r.bodyAsText()))
        }
    }

    /** [ifMatch] null creates: `If-None-Match: *` so an existing resource is never overwritten. */
    suspend fun put(href: String, ics: String, ifMatch: String?): DavWrite {
        val url = resolve(href) ?: return DavWrite.Failed(foreign())
        return write {
            http.request(url) {
                common("PUT")
                if (ifMatch != null) header(HttpHeaders.IfMatch, ifMatch) else header(HttpHeaders.IfNoneMatch, "*")
                setBody(TextContent(ics, ContentType.parse(ICS_TYPE)))
            }
        }
    }

    /** Always conditional: [ifMatch] is the ETag of the copy being deleted. */
    suspend fun delete(href: String, ifMatch: String): DavWrite {
        val url = resolve(href) ?: return DavWrite.Failed(foreign())
        return write {
            http.request(url) {
                common("DELETE")
                header(HttpHeaders.IfMatch, ifMatch)
            }
        }
    }

    /** A new resource's href in the collection. */
    fun child(name: String): String = collection + name

    private suspend fun write(send: suspend () -> HttpResponse): DavWrite = try {
        val r = send()
        when {
            r.status == HttpStatusCode.PreconditionFailed -> DavWrite.Changed
            r.status == HttpStatusCode.NotFound || r.status == HttpStatusCode.Gone -> DavWrite.Missing
            r.status.isSuccess() -> DavWrite.Done(r.headers[HttpHeaders.ETag])
            else -> DavWrite.Failed((r.httpError()).error)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        DavWrite.Failed(networkError(host, e))
    }

    private suspend fun call(method: String, url: String, body: String, depth: String): HttpResponse = http.request(url) {
        common(method)
        header("Depth", depth)
        setBody(TextContent(body, ContentType.parse(DavXml.CONTENT_TYPE)))
    }

    private fun HttpRequestBuilder.common(method: String) {
        this.method = HttpMethod(method)
        authorization()?.let { header(HttpHeaders.Authorization, it) }
        timeout { requestTimeoutMillis = cfg.timeout.inWholeMilliseconds }
    }

    private suspend fun multistatus(r: HttpResponse): List<DavXml.Response>? = try {
        DavXml.multistatus(r.bodyAsText())
    } catch (e: XmlException) {
        null
    }

    private fun bad(what: String): ProviderResult.Failed = ProviderResult.Failed(ProviderError.BadResponse("$host: $what"))

    private fun authorization(): String? {
        val user = cfg.username ?: return null
        return "Basic " + "$user:${cfg.password.orEmpty()}".encodeBase64()
    }

    /**
     * Hrefs are usually absolute paths on the collection's server. A full URL is followed only on the collection's
     * own origin (scheme, host, port): the credentials go with every request, so a server (or a doctored answer)
     * naming another host must not receive them. Null for such an href.
     */
    fun resolve(href: String): String? {
        if (href.startsWith("http://", ignoreCase = true) || href.startsWith("https://", ignoreCase = true)) {
            return href.takeIf { sameOrigin(it) }
        }
        val afterScheme = cfg.url.indexOf("://") + 3
        val origin = cfg.url.indexOf('/', afterScheme).let { if (it < 0) cfg.url else cfg.url.substring(0, it) }
        return if (href.startsWith("/")) origin + href else collection + href
    }

    private fun sameOrigin(url: String): Boolean = try {
        val a = Url(cfg.url)
        val b = Url(url)
        a.protocol == b.protocol && a.host.equals(b.host, ignoreCase = true) && a.port == b.port
    } catch (e: Exception) { // URLParserException: an href that is not a URL is not ours either
        false
    }

    private fun foreign(): ProviderError = ProviderError.BadResponse("$host: named a resource on another server; not followed (the login stays with $host)")

    private companion object {
        const val ICS_TYPE = "text/calendar; charset=utf-8"
    }
}
