package net.prototux.nothingeven.platform.desktop.ui.files

import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.Struct
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.annotations.Position
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.exceptions.DBusException
import org.freedesktop.dbus.exceptions.DBusExecutionException
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant

// org.freedesktop.portal.FileChooser and .Request (xdg-desktop-portal documentation). Wildcards are suppressed for
// dbus-java's signature derivation, as in the Secret Service binding. Unverified on a real bus.

@Suppress("FunctionName")
@JvmSuppressWildcards
@DBusInterfaceName("org.freedesktop.portal.FileChooser")
internal interface FileChooserApi : DBusInterface {
    fun OpenFile(parentWindow: String, title: String, options: Map<String, Variant<*>>): DBusPath
    fun SaveFile(parentWindow: String, title: String, options: Map<String, Variant<*>>): DBusPath
}

@Suppress("FunctionName")
@DBusInterfaceName("org.freedesktop.portal.Request")
internal interface PortalRequestApi : DBusInterface {
    fun Close()

    /** `Response(u response, a{sv} results)`. */
    @JvmSuppressWildcards
    class Response(path: String, val response: UInt32, val results: Map<String, Variant<*>>) : DBusSignal(path, response, results)
}

/** A FileChooser filter `(sa(us))`: a label and its patterns. */
internal class PortalFilterStruct(
    @field:Position(0) val name: String,
    @field:Position(1) val patterns: List<PortalPatternStruct>,
) : Struct()

/** `(us)`: kind 0 = glob, 1 = MIME type. */
internal class PortalPatternStruct(@field:Position(0) val kind: UInt32, @field:Position(1) val pattern: String) : Struct()

/**
 * [PortalBus] on the session bus. Requests use a `handle_token`, so the request path is known (and its
 * Response subscribed) before the call returns. No parent window is passed: the dialog is not tied to ours.
 */
internal class DbusPortalBus private constructor(private val conn: DBusConnection) : PortalBus {
    private val chooser = conn.getRemoteObject(BUS_NAME, OBJECT_PATH, FileChooserApi::class.java)
    private val tokens = AtomicLong()

    override fun version(): Int = call("version") {
        conn.getRemoteObject(BUS_NAME, OBJECT_PATH, Properties::class.java).Get<UInt32>(INTERFACE, "version").toInt()
    }

    override fun start(method: PortalMethod, title: String, options: PortalOptions): PendingRequest = call(method.name) {
        val token = "nothingeven${tokens.incrementAndGet()}"
        val path = requestPath(conn.uniqueName, token)
        val request = conn.getRemoteObject(BUS_NAME, path, PortalRequestApi::class.java)
        val answer = CompletableDeferred<PortalResponse>()
        val subscription = conn.addSigHandler(PortalRequestApi.Response::class.java, request) { signal ->
            answer.complete(PortalResponse(signal.response.toInt(), uris(signal.results)))
        }
        try {
            val variants = variantsOf(options) + ("handle_token" to Variant(token))
            val returned = when (method) {
                PortalMethod.OpenFile -> chooser.OpenFile("", title, variants)
                PortalMethod.SaveFile -> chooser.SaveFile("", title, variants)
            }
            // Portals older than 0.9 ignore handle_token: their Response would come on a path nobody listens to.
            if (returned.path != path) {
                runCatching { conn.getRemoteObject(BUS_NAME, returned.path, PortalRequestApi::class.java).Close() }
                throw FilePickerException("the portal ignored handle_token (xdg-desktop-portal older than 0.9)")
            }
        } catch (e: Exception) {
            runCatching { subscription.close() }
            throw e
        }
        object : PendingRequest {
            override val response = answer

            override fun close() {
                runCatching { subscription.close() }
                if (answer.isCompleted) return
                answer.cancel()
                // May throw a D-Bus exception; the picker ignores it (the dialog may already be gone).
                request.Close()
            }
        }
    }

    override fun close() = conn.close()

    private inline fun <T> call(what: String, block: () -> T): T = try {
        block()
    } catch (e: DBusExecutionException) {
        throw FilePickerException("portal $what: ${e.type}: ${e.message}", e)
    } catch (e: DBusException) {
        throw FilePickerException("portal $what: ${e.message}", e)
    }

    companion object {
        private const val BUS_NAME = "org.freedesktop.portal.Desktop"
        private const val OBJECT_PATH = "/org/freedesktop/portal/desktop"
        private const val INTERFACE = "org.freedesktop.portal.FileChooser"
        private const val GLOB = 0L

        /** Connects and reads the FileChooser version; throws [FilePickerException] when there is no portal. */
        fun connect(): DbusPortalBus {
            val conn = try {
                DBusConnectionBuilder.forSessionBus().withShared(false).build()
            } catch (e: DBusException) {
                throw FilePickerException("no session bus: ${e.message}", e)
            }
            return try {
                DbusPortalBus(conn).also { it.version() }
            } catch (e: Exception) {
                conn.close()
                throw e as? FilePickerException ?: FilePickerException("no file chooser portal: ${e.message}", e)
            }
        }

        /** The Request path the portal uses for [token] (sender `:1.42` becomes `1_42`). */
        fun requestPath(uniqueName: String, token: String): String =
            "/org/freedesktop/portal/desktop/request/${uniqueName.removePrefix(":").replace('.', '_')}/$token"

        @Suppress("UNCHECKED_CAST")
        private fun uris(results: Map<String, Variant<*>>): List<String> = (results["uris"]?.value as? List<String>).orEmpty()

        private fun variantsOf(o: PortalOptions): Map<String, Variant<*>> = buildMap {
            if (o.multiple) put("multiple", Variant(true))
            if (o.directory) put("directory", Variant(true))
            o.currentName?.let { put("current_name", Variant(it)) }
            if (o.filters.isNotEmpty()) {
                val filters = o.filters.map { f -> PortalFilterStruct(f.label, f.globs.map { PortalPatternStruct(UInt32(GLOB), it) }) }
                put("filters", Variant(filters, "a(sa(us))"))
                put("current_filter", Variant(filters.first(), "(sa(us))"))
            }
        }
    }
}
