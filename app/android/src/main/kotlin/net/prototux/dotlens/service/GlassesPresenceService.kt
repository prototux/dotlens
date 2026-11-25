package net.prototux.nothingeven.service

import android.companion.AssociationInfo
import android.companion.CompanionDeviceService
import android.companion.DevicePresenceEvent
import android.util.Log
import net.prototux.nothingeven.NothingEvenApplication
import net.prototux.nothingeven.platform.android.companion.CompanionApi
import net.prototux.nothingeven.platform.android.permissions.canStartLinkService

/**
 * D50: Android binds this service when an associated device (the glasses' right lens, the ring) comes into BLE range
 * or connects, after a reboot too, without the app being open; it then starts [LinkService], which reconnects
 * through the pending autoConnect as always (D26: no wake lock while waiting). The companion association lets
 * the app start that foreground service from the background (REQUEST_COMPANION_START_FOREGROUND_SERVICES_FROM_BACKGROUND,
 * implied by REQUEST_COMPANION_RUN_IN_BACKGROUND). A device leaving is only logged: the link service keeps its
 * pending reconnect, so walking back into range reconnects without a new start.
 *
 * Android calls one of the three entry points per API level ([CompanionApi]); a start while the link service runs
 * is a no-op there, so a double delivery does no harm.
 */
class GlassesPresenceService : CompanionDeviceService() {
    private val app get() = application as? NothingEvenApplication

    /** API 36+. */
    override fun onDevicePresenceEvent(event: DevicePresenceEvent) {
        val what = "association ${event.associationId} ${CompanionApi.eventName(event.event)}"
        if (CompanionApi.appeared(event.event)) appeared(what) else note(what)
    }

    /** API 33-35. */
    @Deprecated("API 33-35; onDevicePresenceEvent from 36")
    override fun onDeviceAppeared(associationInfo: AssociationInfo) = appeared("association ${associationInfo.id} in range")

    @Deprecated("API 33-35; onDevicePresenceEvent from 36")
    override fun onDeviceDisappeared(associationInfo: AssociationInfo) = note("association ${associationInfo.id} out of range")

    /** API 31-32. */
    @Deprecated("API 31-32")
    override fun onDeviceAppeared(address: String) = appeared("$address in range")

    @Deprecated("API 31-32")
    override fun onDeviceDisappeared(address: String) = note("$address out of range")

    private fun appeared(what: String) {
        if (!canStartLinkService(this)) {
            note("$what; the link service cannot start without the Nearby devices permission")
            return
        }
        try {
            LinkService.start(this)
            note("$what; link service started")
        } catch (e: IllegalStateException) {
            // ForegroundServiceStartNotAllowedException: no association privilege (declined, or removed in Settings).
            note("$what; Android refused to start the link service from the background: ${e.message}")
        }
    }

    private fun note(text: String) {
        val line = "background: $text"
        app?.graph?.diagnostics?.append(line) ?: Log.i(TAG, line)
    }

    private companion object {
        const val TAG = "NothingEven.presence"
    }
}
