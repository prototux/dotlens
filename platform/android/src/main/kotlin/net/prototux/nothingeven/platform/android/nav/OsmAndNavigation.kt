package net.prototux.nothingeven.platform.android.nav

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.RemoteException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext
import net.osmand.aidl.IOsmAndAidlCallback
import net.osmand.aidl.IOsmAndAidlInterface
import net.osmand.aidl.navigation.ADirectionInfo
import net.osmand.aidl.navigation.ANavigationUpdateParams
import net.osmand.aidl.navigation.NavigateParams
import net.osmand.aidl.navigation.StopNavigationParams
import net.prototux.nothingeven.core.features.navigate.HandoffApp
import net.prototux.nothingeven.core.features.navigate.NavUpdate
import net.prototux.nothingeven.core.providers.nav.Place
import net.prototux.nothingeven.core.providers.nav.TravelProfile
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * OsmAnd as the navigation app (D28), through its AIDL API (`src/main/aidl`): while [guidance] is collected the
 * app is bound to OsmAnd's `OsmandAidlService`, registered for navigation updates, and bound again when OsmAnd's
 * process dies. OsmAnd refuses the registration (-1) until the user enables NothingEven in OsmAnd's connected-apps
 * settings, so it is retried every [REGISTER_RETRY] ([NavRegistration]). Binder calls run on [Dispatchers.IO], never on the binder
 * thread that delivers the callback (OpenMyGlass's notes on cross-process deadlocks).
 * Unverified on hardware: everything; the AIDL transaction ids come from OsmAnd's source.
 */
class OsmAndNavigation(
    private val context: Context,
    private val log: (String) -> Unit,
    private val packages: List<String> = NavLinks.OSMAND_PACKAGES,
) : HandoffApp {
    override val id = "osmand"

    @Volatile
    private var api: IOsmAndAidlInterface? = null

    /** Teardowns finish after their flow is gone (see [NavRegistration.finish]). */
    private val teardown = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun guidance(): Flow<NavUpdate> = callbackFlow {
        val translate = OsmAndGuidance()
        val callback = object : IOsmAndAidlCallback.Stub() {
            override fun updateNavigationInfo(directionInfo: ADirectionInfo?) {
                val info = directionInfo ?: return
                synchronized(translate) { translate.update(info.distanceTo, info.turnType) }?.let { trySend(it) }
            }
        }
        val registration = NavRegistration<IOsmAndAidlInterface>(this + Dispatchers.IO, REGISTER_RETRY) { register(it, callback) }
        val boundHere = AtomicReference<IOsmAndAidlInterface?>(null)

        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                val bound = IOsmAndAidlInterface.Stub.asInterface(service)
                api = bound
                boundHere.set(bound)
                registration.start(bound)
            }

            override fun onServiceDisconnected(name: ComponentName) {
                // The system binds again when OsmAnd's process comes back.
                api = null
                boundHere.set(null)
                registration.lost()
                synchronized(translate) { translate.lost() }?.let { trySend(it) }
            }

            override fun onBindingDied(name: ComponentName) {
                // A dead binding never reconnects by itself (ServiceConnection docs): unbind and bind again.
                onServiceDisconnected(name)
                val self = this
                context.unbindService(self)
                launch {
                    delay(REBIND_DELAY)
                    if (!bind(self)) log("navigate: OsmAnd is gone, not bound again")
                }
            }

            override fun onNullBinding(name: ComponentName) {
                log("navigate: OsmAnd refused the binding")
            }
        }

        if (!bind(connection)) log("navigate: OsmAnd (${packages.joinToString()}) is not installed or not visible to this app")
        awaitClose {
            boundHere.getAndSet(null)?.let { mine -> if (api === mine) api = null }
            // Off the closing thread (blocking IPC), in a scope that outlives this flow: first the registration in
            // flight, then the unregister, then the unbind (unbinding first could kill the binder under it).
            teardown.launch {
                registration.finish(::unregister)
                try {
                    context.unbindService(connection)
                } catch (_: IllegalArgumentException) {
                    // Never bound.
                }
            }
        }
    }

    override suspend fun navigate(to: Place, profile: TravelProfile): Boolean {
        val bound = api
        if (bound != null) {
            val params = NavigateParams(
                startName = null, startLat = 0.0, startLon = 0.0, // 0,0: from the current position
                destName = to.name, destLat = to.position.lat, destLon = to.position.lon,
                profile = NavLinks.osmAndProfile(profile), force = true, needLocationPermission = true,
            )
            val ok = withContext(Dispatchers.IO) {
                try {
                    bound.navigate(params)
                } catch (e: RemoteException) {
                    log("navigate: OsmAnd navigate failed: $e")
                    false
                }
            }
            if (ok) return true
        }
        return context.openIn(NavLinks.osmAnd(to.position), packages, log)
    }

    override suspend fun stop() {
        val bound = api ?: return
        withContext(Dispatchers.IO) {
            try {
                bound.stopNavigation(StopNavigationParams())
            } catch (e: RemoteException) {
                log("navigate: OsmAnd stop failed: $e")
            }
        }
    }

    private fun bind(connection: ServiceConnection): Boolean = packages.any { pkg ->
        val intent = Intent(SERVICE_ACTION).setPackage(pkg)
        try {
            context.bindService(intent, connection, Context.BIND_AUTO_CREATE)
        } catch (e: SecurityException) {
            log("navigate: binding OsmAnd ($pkg) refused: ${e.message}")
            false
        }
    }

    private fun register(bound: IOsmAndAidlInterface, callback: IOsmAndAidlCallback): Long = try {
        // -1: not allowed; OsmAnd's UNKNOWN_API_ERROR is negative too.
        val id = bound.registerForNavigationUpdates(ANavigationUpdateParams(subscribeToUpdates = true), callback)
        if (id < 0) log("navigate: OsmAnd refused navigation updates ($id); enable NothingEven in OsmAnd's connected apps")
        if (id < 0) NavRegistration.NOT_REGISTERED else id
    } catch (e: RemoteException) {
        log("navigate: OsmAnd registration failed: $e")
        NavRegistration.NOT_REGISTERED
    }

    private fun unregister(bound: IOsmAndAidlInterface, id: Long) {
        try {
            bound.registerForNavigationUpdates(ANavigationUpdateParams(subscribeToUpdates = false, callbackId = id), null)
        } catch (e: RemoteException) {
            log("navigate: OsmAnd unregister failed: $e")
        }
    }

    companion object {
        /** OsmAnd's manifest: `<service android:name="net.osmand.aidl.OsmandAidlService">` with this action. */
        const val SERVICE_ACTION = "net.osmand.aidl.OsmandAidlService"

        val REGISTER_RETRY: Duration = 30.seconds
        val REBIND_DELAY: Duration = 5.seconds
    }
}
