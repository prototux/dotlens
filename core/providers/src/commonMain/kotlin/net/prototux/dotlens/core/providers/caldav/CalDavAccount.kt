package net.prototux.dotlens.core.providers.caldav

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import net.prototux.dotlens.core.net.FeatureId
import net.prototux.dotlens.core.net.HttpFactory
import net.prototux.dotlens.core.providers.BuildResult
import net.prototux.dotlens.core.providers.ConnectionTest
import net.prototux.dotlens.core.providers.Provider
import net.prototux.dotlens.core.providers.ProviderFactory
import net.prototux.dotlens.core.providers.ProviderKind
import net.prototux.dotlens.core.providers.ProviderResult
import net.prototux.dotlens.core.providers.http.sameOrigin
import net.prototux.dotlens.core.providers.settings.SettingField
import net.prototux.dotlens.core.providers.settings.SettingType
import net.prototux.dotlens.core.providers.settings.SettingValue
import net.prototux.dotlens.core.providers.settings.SettingValues
import net.prototux.dotlens.core.providers.settings.SettingsSchema
import net.prototux.dotlens.core.providers.tasks.caldav.DavClient
import net.prototux.dotlens.core.providers.tasks.caldav.DavConfig
import kotlin.time.Duration.Companion.seconds

/**
 * One CalDAV sign-in shared by Calendar, Notes (VJOURNAL) and QuickList (VTODO) (decision D44): the server URL, the
 * user name and the password (SecretStore). Each app keeps which collection it uses; [at] gives the login for it.
 * Several accounts are instances of this kind (`caldav`, `caldav-2`, see [net.prototux.dotlens.core.providers.ProviderInstances]).
 */
interface CalDavAccount : Provider, ConnectionTest {
    /** The login at the account's own URL (a calendar home, a principal or one collection). */
    val login: DavConfig

    /**
     * The login for [collection]: an absolute URL is used as it is, a path is taken relative to the account URL,
     * and an empty one is the account URL itself (an account set up with a collection's URL). On another server
     * than the account's the user name and password are left out: that server may only be asked without them.
     */
    fun at(collection: String): DavConfig {
        val url = resolve(login.url, collection.trim())
        return if (url == login.url || sameOrigin(url, login.url)) login.copy(url = url) else login.copy(url = url, username = null, password = null)
    }

    companion object Kind : ProviderKind<CalDavAccount>("caldav_account") {
        /** The first account's id; the others are `caldav-2`, `caldav-3`... */
        const val DEFAULT_ID = "caldav"

        internal fun resolve(base: String, collection: String): String = when {
            collection.isEmpty() -> base
            collection.startsWith("http://", ignoreCase = true) || collection.startsWith("https://", ignoreCase = true) -> collection
            collection.startsWith("/") -> origin(base) + collection
            else -> base.trimEnd('/') + "/" + collection
        }

        private fun origin(url: String): String {
            val afterScheme = url.indexOf("://").let { if (it < 0) 0 else it + 3 }
            return url.indexOf('/', afterScheme).let { if (it < 0) url else url.substring(0, it) }
        }
    }
}

internal class DavAccount(override val login: DavConfig, private val http: HttpClient) : CalDavAccount {
    /** One PROPFIND at the account URL: the server answers and accepts the login. */
    override suspend fun testConnection(): ProviderResult<String> = DavClient(login, http).signIn()
}

/**
 * A provider factory whose providers sign in with a [CalDavAccount] the user picked (its `account` field): the app
 * graph builds that account and passes its [login]; null when none is picked or it is not set up.
 */
interface CalDavAccountUser<P : Provider> {
    fun build(raw: Map<String, SettingValue>, login: CalDavAccount?, http: HttpFactory): BuildResult<P>

    companion object {
        /** The field naming the account's provider id; empty or absent: [CalDavAccount.DEFAULT_ID]. */
        const val ACCOUNT = "account"

        fun accountId(raw: Map<String, SettingValue>): String =
            (raw[ACCOUNT] as? SettingValue.Text)?.value?.trim()?.ifEmpty { null } ?: CalDavAccount.DEFAULT_ID
    }
}

object CalDavAccountFactory : ProviderFactory<DavConfig, CalDavAccount> {
    override val kind: ProviderKind<CalDavAccount> = CalDavAccount
    override val id = CalDavAccount.DEFAULT_ID
    override val evenCloud = false
    override val schema = SettingsSchema(
        listOf(
            SettingField(
                "url", SettingType.Url, "Server", required = true,
                help = "e.g. https://cloud.example/remote.php/dav/ or https://radicale.lan:5232/me/; each app picks its collection. The login is sent to this server only",
            ),
            SettingField("username", SettingType.Text, "User name"),
            SettingField("password", SettingType.Secret, "Password", help = "An app password where the server offers them"),
            SettingField("timeout", SettingType.Real, "Timeout (s)", default = SettingValue.Real(30.0), range = 1.0..300.0),
        ),
    )

    override fun config(values: SettingValues) = DavConfig(
        url = values.text("url").trim(),
        username = values.textOrNull("username")?.trim()?.takeIf { it.isNotEmpty() },
        password = values.textOrNull("password")?.takeIf { it.isNotEmpty() },
        timeout = values.real("timeout").seconds,
    )

    override fun create(cfg: DavConfig, http: HttpFactory): CalDavAccount =
        DavAccount(cfg, http.client(FeatureId("provider:caldav_account/$id")) { install(HttpTimeout) })
}
