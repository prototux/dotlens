package net.prototux.nothingeven.platform.android.dfu

import no.nordicsemi.android.dfu.DfuBaseService

/**
 * The Nordic DFU service the ring update runs in. The app subclasses it to name the activity its notification
 * opens (`getNotificationTarget`) and declares the subclass in its manifest with
 * `android:foregroundServiceType="connectedDevice"`.
 */
abstract class RingDfuServiceBase : DfuBaseService() {
    override fun isDebug(): Boolean = false
}
