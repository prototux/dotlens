package net.prototux.nothingeven.platform.android.companion

/** How a companion dialog ended, from its activity result code or the callback's failure code. */
enum class DialogEnd { Associated, Declined, NotFound, Failed }

/**
 * The Companion Device Manager per API level (developer.android.com reference, CompanionDeviceManager,
 * CompanionDeviceService, DevicePresenceEvent):
 * - 31-32: `associate(request, callback, handler)`, `onDeviceFound`, the device in the result's `EXTRA_DEVICE`,
 *   `getAssociations()` (addresses), `disassociate(address)`, `startObservingDevicePresence(address)` and
 *   `CompanionDeviceService.onDeviceAppeared(address)`;
 * - 33-35: `associate(request, executor, callback)`, `onAssociationPending`/`onAssociationCreated`,
 *   `getMyAssociations()` (`AssociationInfo` with an id), `disassociate(id)`, `onDeviceAppeared(AssociationInfo)`;
 * - 36+: `startObservingDevicePresence(ObservingDevicePresenceRequest)` by association id and
 *   `CompanionDeviceService.onDevicePresenceEvent`; the address forms are deprecated.
 */
object CompanionApi {
    const val ASSOCIATION_INFO = 33
    const val PRESENCE_REQUEST = 36

    // CompanionDeviceManager.RESULT_* (API 34 constants; 31-33 return Activity.RESULT_OK / RESULT_CANCELED, the same values).
    private const val RESULT_OK = -1
    private const val RESULT_CANCELED = 0
    private const val RESULT_USER_REJECTED = 1
    private const val RESULT_DISCOVERY_TIMEOUT = 2

    // DevicePresenceEvent.EVENT_* (API 36).
    const val EVENT_BLE_APPEARED = 0
    const val EVENT_BLE_DISAPPEARED = 1
    const val EVENT_BT_CONNECTED = 2
    const val EVENT_BT_DISCONNECTED = 3
    const val EVENT_ASSOCIATION_REMOVED = 6

    /** The dialog's result code: cancelled (dismissed, screen locked) counts as declined; 3 internal, 4 security error. */
    fun end(resultCode: Int): DialogEnd = when (resultCode) {
        RESULT_OK -> DialogEnd.Associated
        RESULT_CANCELED, RESULT_USER_REJECTED -> DialogEnd.Declined
        RESULT_DISCOVERY_TIMEOUT -> DialogEnd.NotFound
        else -> DialogEnd.Failed
    }

    /** Presence observation by association id (36+) or by address (31-35). */
    fun observesById(sdk: Int): Boolean = sdk >= PRESENCE_REQUEST

    fun hasAssociationInfo(sdk: Int): Boolean = sdk >= ASSOCIATION_INFO

    /** A presence event that means the device is in reach: the link service should run. */
    fun appeared(event: Int): Boolean = event == EVENT_BLE_APPEARED || event == EVENT_BT_CONNECTED

    fun eventName(event: Int): String = when (event) {
        EVENT_BLE_APPEARED -> "in BLE range"
        EVENT_BLE_DISAPPEARED -> "out of BLE range"
        EVENT_BT_CONNECTED -> "connected"
        EVENT_BT_DISCONNECTED -> "disconnected"
        EVENT_ASSOCIATION_REMOVED -> "association removed"
        else -> "event $event"
    }

    /** Addresses as Android 33+ compares them; below 33 the stored string is case-sensitive, so it is matched by this. */
    fun sameAddress(a: String, b: String): Boolean = a.equals(b, ignoreCase = true)
}
