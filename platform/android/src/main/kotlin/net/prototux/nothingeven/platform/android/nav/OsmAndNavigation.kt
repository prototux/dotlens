package net.prototux.nothingeven.platform.android.nav

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.RemoteException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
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
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * OsmAnd as the navigation app (D28), through its AIDL API (`src/main/aidl`): while [guidance] is collected the
 * app is bound to OsmAnd's `OsmandAidlService`, registered for navigation updates, and bound again when OsmAnd's
 * process dies. OsmAnd refuses the registration (-1) until the user enables NothingEven in OsmAnd's connected-apps
 * settings, so it is retried every [REGISTER_RETRY]. Binder calls run on [Dispatchers.IO], never on the binder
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

    override fun guidance(): Flow<NavUpdate> = callbackFlow {
        val translate = OsmAndGuidance()
        val callback = object : IOsmAndAidlCallback.Stub() {
            override fun updateNavigationInfo(directionInfo: ADirectionInfo?) {
                val info = directionInfo ?: return
                synchronized(translate) { translate.update(info.distanceTo, info.turnType) }?.let { trySend(it) }
            }
        }
        val callbackId = AtomicLong(NOT_REGISTERED)
        val registering = AtomicReference<Job?>(null)

        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                val bound = IOsmAndAidlInterface.Stub.asInterface(service)
                api = bound
                val job = launch(Dispatchers.IO) {
                    while (callbackId.get() == NOT_REGISTERED) {
                        callbackId.set(register(bound, callback))
                        if (callbackId.get() == NOT_REGISTERED) delay(REGISTER_RETRY)
                    }
                }
                registering.getAndSet(job)?.cancel()
            }

            override fun onServiceDisconnected(name: ComponentName) {
                // The system binds again when OsmAnd's process comes back.
                api = null
                callbackId.set(NOT_REGISTERED)
                registering.getAndSet(null)?.cancel()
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
            registering.getAndSet(null)?.cancel()
            val bound = api
            val id = callbackId.get()
            if (bound != null && id != NOT_REGISTERED) {
                // Unregistering is a blocking IPC; off the closing thread.
                Thread { unregister(bound, id) }.start()
            }
            api = null
            try {
                context.unbindService(connection)
            } catch (_: IllegalArgumentException) {
                // Never bound.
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
        if (id < 0) NOT_REGISTERED else id
    } catch (e: RemoteException) {
        log("navigate: OsmAnd registration failed: $e")
        NOT_REGISTERED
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

        const val NOT_REGISTERED = -1L
        val REGISTER_RETRY: Duration = 30.seconds
        val REBIND_DELAY: Duration = 5.seconds
    }
}
