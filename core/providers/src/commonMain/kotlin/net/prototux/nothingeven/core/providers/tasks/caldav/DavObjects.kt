package net.prototux.nothingeven.core.providers.tasks.caldav

import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderResult
import kotlin.time.Clock
import kotlin.uuid.Uuid

/** What a conditional edit of one resource came to; [T] is the back-end's record type. */
internal sealed interface DavEdit<out T> {
    data class Saved<T>(val record: T) : DavEdit<T>

    /** The resource is no longer the copy the caller read; [current] is the server's (null: gone). */
    data class Conflict<T>(val current: T?) : DavEdit<T>

    data class Failed(val error: ProviderError) : DavEdit<Nothing>
}

/**
 * Create / edit / delete of single-component objects in one collection, with the ETag rules both back-ends share:
 * an edit re-reads the resource, refuses when its ETag is not [expected] (someone else wrote it), changes only
 * the properties [change] touches and writes with `If-Match`; a 412 on the way is a conflict as well. A write is
 * never unconditional: without an ETag from the caller or the server it is refused (a delete without [expected]
 * fetches the resource's ETag first).
 */
internal class DavObjects<T>(
    private val dav: DavClient,
    private val component: String,
    private val clock: Clock,
    /** The record for a resource, null when it holds no [component]. */
    private val read: (DavResource) -> T?,
) {
    suspend fun create(props: List<String>): DavEdit<T> {
        val uid = Uuid.random().toString()
        val now = ICalText.utc(clock.now())
        val ics = ICalText.create(component, listOf("UID:$uid", "DTSTAMP:$now", "CREATED:$now", "LAST-MODIFIED:$now") + props)
        val href = dav.child("$uid.ics")
        return when (val w = dav.put(href, ics.render(), ifMatch = null)) {
            is DavWrite.Done -> saved(DavResource(href, w.etag, ics.render()))
            DavWrite.Changed -> DavEdit.Failed(ProviderError.BadResponse("${dav.host}: $href exists already"))
            DavWrite.Missing -> DavEdit.Failed(ProviderError.BadResponse("${dav.host}: the collection is gone"))
            is DavWrite.Failed -> DavEdit.Failed(w.error)
        }
    }

    suspend fun edit(href: String, expected: String?, change: (ICalText) -> Unit): DavEdit<T> {
        val current = when (val r = dav.get(href)) {
            is ProviderResult.Failed -> return DavEdit.Failed(r.error)
            is ProviderResult.Ok -> r.value ?: return DavEdit.Conflict(null)
        }
        if (expected != null && current.etag != null && current.etag != expected) return DavEdit.Conflict(read(current))
        val ics = ICalText.parse(current.data, component)
        if (!ics.valid) return DavEdit.Failed(ProviderError.BadResponse("${dav.host}: $href holds no $component"))
        val ifMatch = current.etag ?: expected ?: return noEtag()
        change(ics)
        val now = ICalText.utc(clock.now())
        ics.set("LAST-MODIFIED", now)
        ics.set("DTSTAMP", now)
        val text = ics.render()
        return when (val w = dav.put(href, text, ifMatch = ifMatch)) {
            is DavWrite.Done -> saved(DavResource(href, w.etag, text))
            DavWrite.Changed, DavWrite.Missing -> conflict(href)
            is DavWrite.Failed -> DavEdit.Failed(w.error)
        }
    }

    /** A resource already gone counts as deleted. Without [expected] the current ETag is fetched first. */
    suspend fun delete(href: String, expected: String?, record: T): DavEdit<T> {
        val ifMatch = expected ?: when (val r = dav.get(href)) {
            is ProviderResult.Failed -> return DavEdit.Failed(r.error)
            is ProviderResult.Ok -> (r.value ?: return DavEdit.Saved(record)).etag ?: return noEtag()
        }
        return when (val w = dav.delete(href, ifMatch)) {
            is DavWrite.Done, DavWrite.Missing -> DavEdit.Saved(record)
            DavWrite.Changed -> conflict(href)
            is DavWrite.Failed -> DavEdit.Failed(w.error)
        }
    }

    /** Writing without `If-Match` could overwrite or delete a copy nobody here has seen. */
    private fun noEtag(): DavEdit<T> =
        DavEdit.Failed(ProviderError.BadResponse("${dav.host}: the server gave no ETag, so nothing was changed (it could overwrite another copy)"))

    /** Without an ETag in the PUT answer the resource is read back, so the next edit can be conditional. */
    private suspend fun saved(written: DavResource): DavEdit<T> {
        val resource = if (written.etag != null) written else (dav.get(written.href) as? ProviderResult.Ok)?.value ?: written
        return read(resource)?.let { DavEdit.Saved(it) } ?: DavEdit.Failed(ProviderError.BadResponse("${dav.host}: unreadable $component"))
    }

    private suspend fun conflict(href: String): DavEdit<T> = when (val r = dav.get(href)) {
        is ProviderResult.Ok -> DavEdit.Conflict(r.value?.let(read))
        is ProviderResult.Failed -> DavEdit.Failed(r.error)
    }
}
