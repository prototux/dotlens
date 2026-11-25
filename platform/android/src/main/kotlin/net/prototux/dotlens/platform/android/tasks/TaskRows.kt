package net.prototux.nothingeven.platform.android.tasks

/**
 * The content-provider calls the tasks back-end makes, in plain types so its logic runs on the JVM:
 * [ContentResolverRows] on a phone, a fake in tests. Values are `Long`, `Int`, `String` or null. Calls throw
 * [SecurityException] without the provider's permission.
 */
internal interface TaskRows {
    /** True when a provider answers for [authority] (and is visible to us, Android 11 package visibility). */
    fun installed(authority: String): Boolean

    fun query(uri: String, columns: List<String>, selection: String? = null, args: List<String> = emptyList()): List<Map<String, Any?>>

    /** The new row's id, null when the provider returned no uri. */
    fun insert(uri: String, values: Map<String, Any?>): Long?

    /** Rows changed. */
    fun update(uri: String, values: Map<String, Any?>): Int

    fun delete(uri: String): Int
}

internal fun Map<String, Any?>.long(key: String): Long? = when (val v = this[key]) {
    is Long -> v
    is Int -> v.toLong()
    is String -> v.toLongOrNull()
    else -> null
}

internal fun Map<String, Any?>.string(key: String): String? = this[key]?.toString()
