package net.prototux.nothingeven.service

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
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

/**
 * Foreground service (type `connectedDevice`; `microphone` joins with the mic) that runs the current glasses
 * session (driver + features) and the paired ring's driver through a [LinkSupervisor]: the host's
 * [GlassesHost.wakePolicy] decides the PARTIAL_WAKE_LOCK for the links' timers (g2cc fix 11), and a persistent
 * notification shows the link state. A new session from [GlassesHost] replaces the running one (and its ring)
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

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        notification = LinkNotification(this).also { it.createChannel() }
        wakeLock = PartialWakeLock(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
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
        startForeground(
            LinkNotification.ID,
            notification.build(LinkSummary(LinkPhase.Starting)),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
        )
        true
    } catch (e: SecurityException) {
        Log.w(TAG, "cannot run in the foreground without BLUETOOTH_CONNECT", e)
        false
    } catch (e: ForegroundServiceStartNotAllowedException) {
        Log.w(TAG, "foreground start not allowed now", e)
        false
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
                    onSummary = { notification.show(it) },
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
        scope.cancel()
        wakeLock.release()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "net.prototux.nothingeven.action.STOP_LINK"
        private const val TAG = "NothingEven.link"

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
