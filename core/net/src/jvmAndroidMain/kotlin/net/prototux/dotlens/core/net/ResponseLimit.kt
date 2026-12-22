package net.prototux.dotlens.core.net

import java.io.IOException
import okhttp3.Interceptor
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.Source
import okio.buffer

/**
 * Fails a response body that grows past [maxBytes], counted after decompression: callers read whole bodies into
 * memory, and an endless or crafted answer would end the process. Event streams are left alone, they stay open for
 * hours and their readers cap each line.
 */
internal class ResponseLimit(private val maxBytes: Long = MAX_BYTES) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        val body = response.body
        val type = body.contentType()
        if (response.code == SWITCHING_PROTOCOLS || (type?.type == "text" && type.subtype == "event-stream")) return response
        val limited = Limited(body.source(), maxBytes).buffer().asResponseBody(type, body.contentLength())
        return response.newBuilder().body(limited).build()
    }

    private class Limited(source: Source, private val maxBytes: Long) : ForwardingSource(source) {
        private var total = 0L

        override fun read(sink: Buffer, byteCount: Long): Long {
            val n = super.read(sink, byteCount)
            if (n > 0) total += n
            if (total > maxBytes) throw IOException("the answer is larger than $maxBytes bytes")
            return n
        }
    }

    companion object {
        /** Ours: well above a firmware package, the largest thing the app downloads. */
        const val MAX_BYTES = 64L shl 20
        private const val SWITCHING_PROTOCOLS = 101
    }
}
