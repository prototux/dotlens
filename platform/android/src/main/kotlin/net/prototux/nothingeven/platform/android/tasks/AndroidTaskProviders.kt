package net.prototux.nothingeven.platform.android.tasks

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import net.prototux.nothingeven.core.providers.tasks.TaskBackend

/**
 * The phone's tasks apps for `[quicklist] backend = "android_tasks"`: OpenTasks (`org.dmfs.tasks`) or Tasks.org
 * (`org.tasks.api`), whichever `[quicklist] android_provider` names or, for `auto`, the first installed.
 * The app manifest must declare their permissions and a `<queries>` entry for both authorities (package
 * visibility); the permissions are runtime ones, asked for when the user picks this back-end.
 */
class AndroidTaskProviders(context: Context) {
    private val app = context.applicationContext
    private val rows: TaskRows = ContentResolverRows(app)

    /** The provider to use and the permissions it still needs; null when none is installed. */
    fun pick(configName: String): Picked? {
        val contract = TaskContract.of(configName).firstOrNull { rows.installed(it.authority) } ?: return null
        val missing = listOf(contract.readPermission, contract.writePermission)
            .filter { app.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        return Picked(contract.label, missing, contract)
    }

    /** Null when no provider is installed; a backend without its permissions reports that on every call. */
    fun backend(configName: String, listId: Long?): TaskBackend? = pick(configName)?.let { ProviderTasks(rows, it.contract, listId) }

    class Picked internal constructor(val label: String, val missingPermissions: List<String>, internal val contract: TaskContract)

    companion object {
        /** For the manifest and the permission request. */
        val PERMISSIONS: List<String> = TaskContract.ALL.flatMap { listOf(it.readPermission, it.writePermission) }
        val AUTHORITIES: List<String> = TaskContract.ALL.map { it.authority }
    }
}

/** [TaskRows] over the ContentResolver. */
internal class ContentResolverRows(private val context: Context) : TaskRows {
    private val resolver get() = context.contentResolver

    override fun installed(authority: String): Boolean = context.packageManager.resolveContentProvider(authority, 0) != null

    override fun query(uri: String, columns: List<String>, selection: String?, args: List<String>): List<Map<String, Any?>> {
        val cursor = resolver.query(Uri.parse(uri), columns.toTypedArray(), selection, args.toTypedArray().takeIf { it.isNotEmpty() }, null)
            ?: return emptyList()
        return cursor.use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(columns.withIndex().associate { (i, name) -> name to if (c.isNull(i)) null else c.getString(i) })
                }
            }
        }
    }

    override fun insert(uri: String, values: Map<String, Any?>): Long? =
        resolver.insert(Uri.parse(uri), contentValues(values))?.let { ContentUris.parseId(it) }

    override fun update(uri: String, values: Map<String, Any?>): Int = resolver.update(Uri.parse(uri), contentValues(values), null, null)

    override fun delete(uri: String): Int = resolver.delete(Uri.parse(uri), null, null)

    private fun contentValues(values: Map<String, Any?>) = ContentValues().apply {
        values.forEach { (k, v) ->
            when (v) {
                null -> putNull(k)
                is Long -> put(k, v)
                is Int -> put(k, v)
                is String -> put(k, v)
                is Boolean -> put(k, v)
                else -> put(k, v.toString())
            }
        }
    }
}
