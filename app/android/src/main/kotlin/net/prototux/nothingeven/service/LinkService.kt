package net.prototux.nothingeven.service

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import net.prototux.nothingeven.platform.android.link.LinkPhase
import net.prototux.nothingeven.platform.android.link.LinkSummary
import net.prototux.nothingeven.platform.android.link.LinkSupervisor
import net.prototux.nothingeven.platform.android.link.PartialWakeLock
import net.prototux.nothingeven.platform.android.permissions.Permission
import net.prototux.nothingeven.platform.android.permissions.granted
import net.prototux.nothingeven.ui.graph.Outcome

/**
 * Foreground service (type `connectedDevice`, plus `microphone` while the Even AI capture uses the phone mic through
 * [GlassesHost.micForeground] and `location` while a Navigate trip follows the phone's GPS through
 * [GlassesHost.locationForeground]) that runs the current glasses session (driver + features) and the paired ring's
 * driver through a [LinkSupervisor]: the host's [GlassesHost.wakePolicy] decides the PARTIAL_WAKE_LOCK for the
 * links' timers (g2cc fix 11, D26), and a persistent notification shows the link state and offers the link
 * metrics export (I38). A new session from [GlassesHost] replaces the running one (and its ring)
 * only after it has stopped, so two drivers never share a radio link.
 *
 * Restart-safe: START_STICKY brings it back after the process is killed (with a null intent), a repeated
 * start while running is a no-op, and [onDestroy] cancels the driver (which disconnects the lenses) and
 * releases the wake lock. It stops itself when nothing is paired.
 */
class LinkService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var supervision: Job? = null
    private lateinit var notification: LinkNotification
    private lateinit var wakeLock: PartialWakeLock

    /** What the notification shows; re-used when the foreground types change. */
    @Volatile private var summary = LinkSummary(LinkPhase.Starting)

    /** The while-in-use types held now; written under the [setMicrophone]/[setLocation] lock. */
    @Volatile private var micInUse = false

    @Volatile private var locationInUse = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        notification = LinkNotification(this).also { it.createChannel() }
        wakeLock = PartialWakeLock(this)
        (application as? GlassesHost)?.let { host ->
            host.micForeground.attach(::setMicrophone)
            host.locationForeground.attach(::setLocation)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_EXPORT_METRICS -> {
                exportMetrics(startId)
                return if (supervision?.isActive == true) START_STICKY else START_NOT_STICKY
            }
        }
        if (!enterForeground()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (supervision?.isActive != true) supervision = startSupervisor()
        return START_STICKY
    }

    /** False when Android refuses: BLUETOOTH_CONNECT missing, or a start from the background. */
    private fun enterForeground(): Boolean = try {
        startForeground(LinkNotification.ID, notification.build(summary), foregroundTypes(micInUse, locationInUse))
        true
    } catch (e: SecurityException) {
        Log.w(TAG, "cannot run in the foreground without BLUETOOTH_CONNECT", e)
        false
    } catch (e: ForegroundServiceStartNotAllowedException) {
        Log.w(TAG, "foreground start not allowed now", e)
        false
    }

    /**
     * Adds or drops the `microphone` foreground type, which Android 14+ requires for capturing in the background.
     * Refused without RECORD_AUDIO, and (documented for while-in-use types, unverified here) when the service was
     * started from the background, e.g. restarted by the system; the capture must not record then.
     */
    @Synchronized
    private fun setMicrophone(on: Boolean): Boolean {
        if (on && !granted(this, Permission.RECORD_AUDIO)) {
            Log.w(TAG, "phone microphone refused: RECORD_AUDIO not granted")
            return false
        }
        return applyTypes("microphone", mic = on, location = locationInUse).also { if (it) micInUse = on }
    }

    /**
     * Adds or drops the `location` foreground type, without which Android 10+ stops while-in-use GPS fixes once
     * the app leaves the screen. Refused without ACCESS_FINE_LOCATION, and like the microphone for background starts.
     */
    @Synchronized
    private fun setLocation(on: Boolean): Boolean {
        if (on && !granted(this, Permission.ACCESS_FINE_LOCATION)) {
            Log.w(TAG, "location type refused: ACCESS_FINE_LOCATION not granted")
            return false
        }
        return applyTypes("location", mic = micInUse, location = on).also { if (it) locationInUse = on }
    }

    /** Re-enters the foreground with these while-in-use types; false (logged for [type]) when Android refuses. */
    private fun applyTypes(type: String, mic: Boolean, location: Boolean): Boolean = try {
        startForeground(LinkNotification.ID, notification.build(summary), foregroundTypes(mic, location))
        true
    } catch (e: SecurityException) {
        Log.w(TAG, "foreground type $type refused", e)
        false
    } catch (e: IllegalStateException) {
        // ForegroundServiceStartNotAllowedException and its relatives: not allowed from the background now.
        Log.w(TAG, "foreground type $type not allowed now", e)
        false
    }

    /** Saves the link metrics to Downloads and says where; a service started only for this stops again. */
    private fun exportMetrics(startId: Int) {
        val host = application as? GlassesHost ?: return
        scope.launch {
            val text = when (val r = host.exportLinkMetrics()) {
                is Outcome.Ok -> r.detail ?: "Link metrics saved to Downloads"
                is Outcome.Failed -> r.detail
                is Outcome.Unsupported -> r.detail
            }
            Log.i(TAG, text)
            Handler(Looper.getMainLooper()).post { Toast.makeText(applicationContext, text, Toast.LENGTH_LONG).show() }
            if (supervision?.isActive != true) stopSelf(startId)
        }
    }

    private fun startSupervisor(): Job? {
        val host = application as? GlassesHost ?: run {
            Log.e(TAG, "the Application does not implement GlassesHost; nothing to run")
            stopSelf()
            return null
        }
        return scope.launch {
            // A null session (backend starting or unavailable) just waits for the next one.
            host.sessions.collectLatest { session ->
                if (session == null) return@collectLatest
                LinkSupervisor(
                    driver = session.driver,
                    wakeLock = wakeLock,
                    onSummary = {
                        summary = it
                        notification.show(it)
                    },
                    log = { Log.i(TAG, it) },
                    wakePolicy = host.wakePolicy,
                    // The supervisor runs the ring itself (restart, wake lock), so the body leaves it out.
                    ring = session.ring,
                    body = session::runGlasses,
                ).run()
                // Nothing paired: the UI starts the service again after pairing. Both calls are thread-safe.
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    override fun onDestroy() {
        (application as? GlassesHost)?.let { host ->
            host.micForeground.detach()
            host.locationForeground.detach()
        }
        scope.cancel()
        wakeLock.release()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "net.prototux.nothingeven.action.STOP_LINK"
        const val ACTION_EXPORT_METRICS = "net.prototux.nothingeven.action.EXPORT_LINK_METRICS"
        private const val TAG = "NothingEven.link"

        private fun foregroundTypes(mic: Boolean, location: Boolean): Int = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
            (if (mic) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0) or
            (if (location) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0)

        /**
         * Call from the foreground (an Activity) after [net.prototux.nothingeven.platform.android.permissions.canStartLinkService]:
         * Android 12+ refuses foreground-service starts from the background, and 14+ the type without BLUETOOTH_CONNECT.
         */
        fun start(context: Context) {
            context.startForegroundService(Intent(context, LinkService::class.java))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, LinkService::class.java).setAction(ACTION_STOP))
        }
    }
}
