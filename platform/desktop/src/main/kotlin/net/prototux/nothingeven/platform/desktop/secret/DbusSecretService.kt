package net.prototux.nothingeven.platform.desktop.secret

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.Struct
import org.freedesktop.dbus.Tuple
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.annotations.Position
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.exceptions.DBusException
import org.freedesktop.dbus.exceptions.DBusExecutionException
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.Variant

// The org.freedesktop.Secret.* interfaces (Secret Service API 0.2, specifications.freedesktop.org/secret-service).
// Method names are the D-Bus ones. Wildcards are suppressed: dbus-java derives D-Bus signatures from the Java
// generic types, and `? extends DBusPath` has none. Unverified on a real bus, as the logind binding.

@Suppress("FunctionName")
@JvmSuppressWildcards
@DBusInterfaceName("org.freedesktop.Secret.Service")
internal interface SecretServiceApi : DBusInterface {
    fun OpenSession(algorithm: String, input: Variant<*>): TwoValues<Variant<*>, DBusPath>
    fun SearchItems(attributes: Map<String, String>): TwoValues<List<DBusPath>, List<DBusPath>>
    fun Unlock(objects: List<DBusPath>): TwoValues<List<DBusPath>, DBusPath>
    fun ReadAlias(name: String): DBusPath
}

@Suppress("FunctionName")
@JvmSuppressWildcards
@DBusInterfaceName("org.freedesktop.Secret.Collection")
internal interface SecretCollectionApi : DBusInterface {
    fun CreateItem(properties: Map<String, Variant<*>>, secret: SecretStruct, replace: Boolean): TwoValues<DBusPath, DBusPath>
}

@Suppress("FunctionName")
@DBusInterfaceName("org.freedesktop.Secret.Item")
internal interface SecretItemApi : DBusInterface {
    fun GetSecret(session: DBusPath): SecretStruct
    fun Delete(): DBusPath
}

@Suppress("FunctionName")
@DBusInterfaceName("org.freedesktop.Secret.Session")
internal interface SecretSessionApi : DBusInterface {
    fun Close()
}

@Suppress("FunctionName")
@DBusInterfaceName("org.freedesktop.Secret.Prompt")
internal interface SecretPromptApi : DBusInterface {
    fun Prompt(windowId: String)

    /** `Completed(b dismissed, v result)`. */
    class Completed(path: String, val dismissed: Boolean, val result: Variant<*>) : DBusSignal(path, dismissed, result)
}

/** Two out-arguments of a D-Bus method; generic so dbus-java gets each one's type. */
internal class TwoValues<A, B>(@field:Position(0) val a: A, @field:Position(1) val b: B) : Tuple()

/** The `Secret` struct `(oayays)`: session, algorithm parameters, value, content type. */
internal class SecretStruct(
    @field:Position(0) val session: DBusPath,
    @field:Position(1) val parameters: ByteArray,
    @field:Position(2) val value: ByteArray,
    @field:Position(3) val contentType: String,
) : Struct()

/**
 * [SecretServiceBus] on the session bus. The session uses the `plain` algorithm: values cross the user's own
 * session bus unencrypted, as with most libsecret clients; the DH-AES variant is not implemented.
 */
internal class DbusSecretServiceBus private constructor(
    private val conn: DBusConnection,
    private val promptTimeout: Duration,
) : SecretServiceBus {
    private val service = conn.getRemoteObject(BUS_NAME, SERVICE_PATH, SecretServiceApi::class.java)
    private val session: DBusPath = service.OpenSession("plain", Variant("")).b

    override fun search(attributes: Map<String, String>): Found = call("SearchItems") {
        service.SearchItems(attributes).let { r -> Found(r.a.map { it.path }, r.b.map { it.path }) }
    }

    override fun unlock(objects: List<String>): List<String> = call("Unlock") {
        val r = service.Unlock(objects.map(::DBusPath))
        if (r.b.path == NO_PROMPT) r.a.map { it.path } else if (prompt(r.b.path)) objects else emptyList()
    }

    override fun secret(item: String): ByteArray = call("GetSecret") {
        conn.getRemoteObject(BUS_NAME, item, SecretItemApi::class.java).GetSecret(session).value
    }

    override fun store(label: String, attributes: Map<String, String>, secret: ByteArray) = call("CreateItem") {
        val collection = service.ReadAlias(DEFAULT_ALIAS).path
        if (collection == NO_PROMPT) throw SecretServiceException("the keyring has no default collection")
        if (unlock(listOf(collection)).isEmpty()) throw SecretServiceException("the default collection stayed locked")
        val properties = mapOf<String, Variant<*>>(
            "org.freedesktop.Secret.Item.Label" to Variant(label),
            "org.freedesktop.Secret.Item.Attributes" to Variant(attributes, "a{ss}"),
        )
        val value = SecretStruct(session, ByteArray(0), secret, CONTENT_TYPE)
        val r = conn.getRemoteObject(BUS_NAME, collection, SecretCollectionApi::class.java).CreateItem(properties, value, true)
        if (r.b.path != NO_PROMPT && !prompt(r.b.path)) throw SecretServiceException("saving was dismissed")
    }

    override fun delete(item: String) = call("Delete") {
        val prompt = conn.getRemoteObject(BUS_NAME, item, SecretItemApi::class.java).Delete().path
        if (prompt != NO_PROMPT && !prompt(prompt)) throw SecretServiceException("deleting was dismissed")
    }

    override fun close() {
        try {
            conn.getRemoteObject(BUS_NAME, session.path, SecretSessionApi::class.java).Close()
        } catch (e: DBusExecutionException) {
            // The session ends with the connection anyway.
        } finally {
            conn.close()
        }
    }

    /** Shows the keyring's prompt and waits for `Completed`; false when dismissed. */
    private fun prompt(path: String): Boolean {
        val prompt = conn.getRemoteObject(BUS_NAME, path, SecretPromptApi::class.java)
        val done = CountDownLatch(1)
        var dismissed = true
        conn.addSigHandler(SecretPromptApi.Completed::class.java, prompt) { signal ->
            dismissed = signal.dismissed
            done.countDown()
        }.use {
            prompt.Prompt("")
            if (!done.await(promptTimeout.inWholeMilliseconds, TimeUnit.MILLISECONDS)) {
                throw SecretServiceException("no answer to the keyring prompt within $promptTimeout")
            }
        }
        return !dismissed
    }

    private inline fun <T> call(what: String, block: () -> T): T = try {
        block()
    } catch (e: DBusExecutionException) {
        throw SecretServiceException("$what: ${e.type}: ${e.message}", e)
    } catch (e: DBusException) {
        throw SecretServiceException("$what: ${e.message}", e)
    }

    companion object {
        private const val BUS_NAME = "org.freedesktop.secrets"
        private const val SERVICE_PATH = "/org/freedesktop/secrets"
        private const val DEFAULT_ALIAS = "default"

        /** The spec's "no prompt needed" / "no object" path. */
        private const val NO_PROMPT = "/"
        private const val CONTENT_TYPE = "text/plain; charset=utf8"

        /** The user may have to type the keyring password. */
        val PROMPT_TIMEOUT: Duration = 2.minutes

        /**
         * Connects to the session bus and opens a Secret Service session (activating the service if it is
         * D-Bus activatable). Throws [SecretServiceException] when there is no usable Secret Service.
         */
        fun connect(promptTimeout: Duration = PROMPT_TIMEOUT): DbusSecretServiceBus {
            val conn = try {
                DBusConnectionBuilder.forSessionBus().withShared(false).build()
            } catch (e: DBusException) {
                throw SecretServiceException("no session bus: ${e.message}", e)
            }
            return try {
                DbusSecretServiceBus(conn, promptTimeout).also { it.service.ReadAlias(DEFAULT_ALIAS) }
            } catch (e: DBusExecutionException) {
                conn.close()
                throw SecretServiceException("no Secret Service: ${e.type}: ${e.message}", e)
            } catch (e: DBusException) {
                conn.close()
                throw SecretServiceException("no Secret Service: ${e.message}", e)
            } catch (e: RuntimeException) {
                conn.close()
                throw SecretServiceException("no Secret Service: ${e.message}", e)
            }
        }
    }
}
