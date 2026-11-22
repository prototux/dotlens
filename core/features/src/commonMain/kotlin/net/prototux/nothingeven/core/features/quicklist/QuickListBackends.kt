package net.prototux.nothingeven.core.features.quicklist

import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.data.config.QuickListConfig
import net.prototux.nothingeven.core.data.quicklist.QuickListRepository
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.tasks.CalDavTasks
import net.prototux.nothingeven.core.providers.tasks.LocalTasks
import net.prototux.nothingeven.core.providers.tasks.TaskBackend
import net.prototux.nothingeven.core.providers.tasks.caldav.DavConfig
import kotlin.time.Duration.Companion.seconds

/**
 * Builds the back-end `[quicklist]` names, for [QuickListDeps.backend]. [androidTasks] is the platform's tasks
 * provider (`AndroidTaskProviders.backend` on Android, null on the desktop). The CalDAV client is kept until the
 * URL or user changes; [close] closes it.
 */
class QuickListBackends(
    private val http: HttpFactory,
    private val secrets: SecretStore,
    private val local: QuickListRepository?,
    private val androidTasks: ((provider: String, listId: Long?) -> TaskBackend?)? = null,
) : AutoCloseable {
    private var caldav: Pair<DavConfig, CalDavTasks>? = null

    suspend fun build(c: QuickListConfig): TaskBackend? = when (c.backend) {
        "local" -> local?.let { LocalTasks(it) }
        "android_tasks" -> androidTasks?.invoke(c.androidProvider, c.androidListId)
        "caldav" -> c.caldavUrl.takeIf { it.isNotBlank() }?.let { url ->
            val cfg = DavConfig(url, c.caldavUsername.ifBlank { null }, secrets.get(QuickListConfig.CALDAV_PASSWORD), TIMEOUT)
            caldav?.takeIf { it.first == cfg }?.second ?: CalDavTasks.create(cfg, http).also { fresh ->
                caldav?.second?.close()
                caldav = cfg to fresh
            }
        }
        else -> null
    }

    override fun close() {
        caldav?.second?.close()
        caldav = null
    }

    private companion object {
        val TIMEOUT = 30.seconds
    }
}
