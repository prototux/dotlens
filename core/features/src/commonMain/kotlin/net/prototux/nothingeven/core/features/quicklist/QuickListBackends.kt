package net.prototux.nothingeven.core.features.quicklist

import net.prototux.nothingeven.core.data.config.QuickListConfig
import net.prototux.nothingeven.core.data.quicklist.QuickListRepository
import net.prototux.nothingeven.core.features.CachedClient
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.caldav.CalDavAccount
import net.prototux.nothingeven.core.providers.tasks.CalDavTasks
import net.prototux.nothingeven.core.providers.tasks.LocalTasks
import net.prototux.nothingeven.core.providers.tasks.TaskBackend
import net.prototux.nothingeven.core.providers.tasks.caldav.DavConfig

/**
 * Builds the back-end `[quicklist]` names, for [QuickListDeps.backend]. [androidTasks] is the platform's tasks
 * provider (`AndroidTaskProviders.backend` on Android, null on the desktop). The task list signs in with the CalDAV
 * account `[quicklist] caldav_account` names ([account]: built from Providers, null when not set up; D44). The
 * CalDAV client is kept until the login changes (one client even when sessions and the UI ask at once); [close]
 * closes it.
 */
class QuickListBackends(
    private val http: HttpFactory,
    private val account: suspend (id: String) -> CalDavAccount?,
    private val local: QuickListRepository?,
    private val androidTasks: ((provider: String, listId: Long?) -> TaskBackend?)? = null,
) : AutoCloseable {
    private val caldav = CachedClient<DavConfig, CalDavTasks>()

    suspend fun build(c: QuickListConfig): TaskBackend? = when (c.backend) {
        "local" -> local?.let { LocalTasks(it) }
        "android_tasks" -> androidTasks?.invoke(c.androidProvider, c.androidListId)
        "caldav" -> account(c.caldavAccount.ifBlank { CalDavAccount.DEFAULT_ID })?.at(c.caldavUrl)
            ?.takeIf { it.url.isNotBlank() }
            ?.let { login -> caldav.get(login) { CalDavTasks.create(it, http) } }
        else -> null
    }

    override fun close() = caldav.close()
}
