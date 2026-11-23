package net.prototux.nothingeven.platform.android.companion

import android.bluetooth.BluetoothDevice
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.BluetoothLeDeviceFilter
import android.companion.CompanionDeviceManager
import android.companion.DeviceFilter
import android.companion.ObservingDevicePresenceRequest
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Parcelable
import android.os.PowerManager
import android.provider.Settings
import java.util.regex.Pattern
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes

/**
 * D50, the thin adapter on `CompanionDeviceManager` and `PowerManager` (the logic is in [CompanionFilters],
 * [CompanionApi] and the :ui `LiveBackgroundAccess`). The dialogs need the visible Activity, which sets [launcher]
 * while started and hands the results back through [dialogResult] and [batteryResult]. Never throws.
 */
class AndroidCompanion(private val context: Context, private val log: (String) -> Unit = {}) {
    private val cdm: CompanionDeviceManager? = context.getSystemService(CompanionDeviceManager::class.java)
    private val sdk = Build.VERSION.SDK_INT

    /** The phone offers companion associations (`FEATURE_COMPANION_DEVICE_SETUP`, which every CDM call requires). */
    val supported: Boolean = cdm != null && context.packageManager.hasSystemFeature(PackageManager.FEATURE_COMPANION_DEVICE_SETUP)

    /** Starts an IntentSender (the companion dialog) or an Intent (the battery prompt) for a result; null while no Activity is visible. */
    @Volatile
    var launcher: Launcher? = null

    interface Launcher {
        fun dialog(sender: IntentSender)
        fun settings(intent: Intent)
    }

    data class Association(val id: Int?, val address: String)

    sealed interface Associated {
        data class Ok(val association: Association) : Associated

        data class Ended(val end: DialogEnd, val reason: String) : Associated
    }

    @Volatile
    private var pending: CompletableDeferred<Associated>? = null

    @Volatile
    private var batteryPending: CompletableDeferred<Unit>? = null

    /** This app's associations; empty when unsupported or unreadable. */
    fun associations(): List<Association> = guard(emptyList()) {
        val m = cdm ?: return@guard emptyList()
        if (CompanionApi.hasAssociationInfo(sdk)) {
            m.myAssociations.mapNotNull { a -> a.deviceMacAddress?.toString()?.let { Association(a.id, it.uppercase()) } }
        } else {
            @Suppress("DEPRECATION")
            m.associations.map { Association(null, it) }
        }
    }

    /**
     * Shows the dialog for a device matching [filters] and returns how it ended. The picked device must be
     * [expected]: any other one is disassociated again and reported as a failure.
     */
    suspend fun associate(filters: List<FilterSpec>, expected: String): Associated {
        val m = cdm ?: return Associated.Ended(DialogEnd.Failed, "This phone has no companion device manager")
        if (launcher == null) return Associated.Ended(DialogEnd.Failed, "Open the app to answer Android's dialog")
        val request = try {
            AssociationRequest.Builder().apply { filters.forEach { addDeviceFilter(filter(it)) } }.setSingleDevice(true).build()
        } catch (e: IllegalArgumentException) {
            return Associated.Ended(DialogEnd.Failed, "Bad device filter: ${e.message}")
        }
        val done = CompletableDeferred<Associated>().also { pending = it }
        val callback = object : CompanionDeviceManager.Callback() {
            override fun onAssociationPending(intentSender: IntentSender) = show(intentSender)

            @Deprecated("API 31-32 only", ReplaceWith("onAssociationPending(intentSender)"))
            override fun onDeviceFound(intentSender: IntentSender) = show(intentSender)

            override fun onAssociationCreated(associationInfo: AssociationInfo) {
                done.complete(created(associationInfo))
            }

            override fun onFailure(error: CharSequence?) {
                done.complete(Associated.Ended(DialogEnd.Failed, error?.toString() ?: "the companion dialog failed"))
            }

            // API 36+: the reason as a RESULT_* code too.
            override fun onFailure(errorCode: Int, error: CharSequence?) {
                done.complete(Associated.Ended(CompanionApi.end(errorCode), error?.toString() ?: "code $errorCode"))
            }
        }
        // Callbacks on the main thread; the launcher posts to the Activity's UI thread itself.
        val started = guard(false) {
            if (CompanionApi.hasAssociationInfo(sdk)) {
                m.associate(request, context.mainExecutor, callback)
            } else {
                @Suppress("DEPRECATION")
                m.associate(request, callback, Handler(Looper.getMainLooper()))
            }
            true
        }
        if (!started) return Associated.Ended(DialogEnd.Failed, "Android refused to show the companion dialog")
        // The dialog searches for up to 20 s (RESULT_DISCOVERY_TIMEOUT), then waits for the user.
        val result = withTimeoutOrNull(DIALOG_TIMEOUT) { done.await() } ?: Associated.Ended(DialogEnd.Failed, "No answer from the companion dialog")
        pending = null
        if (result is Associated.Ok && !CompanionApi.sameAddress(result.association.address, expected)) {
            disassociate(result.association.address)
            return Associated.Ended(DialogEnd.Failed, "Android picked another device (${result.association.address}); try again near the paired one")
        }
        return result
    }

    private fun show(sender: IntentSender) {
        val l = launcher
        if (l == null) {
            pending?.complete(Associated.Ended(DialogEnd.Failed, "The app left the screen before Android's dialog opened"))
            return
        }
        guard(Unit) { l.dialog(sender) }
    }

    private fun created(info: AssociationInfo): Associated =
        info.deviceMacAddress?.toString()?.let { Associated.Ok(Association(info.id, it.uppercase())) }
            ?: Associated.Ended(DialogEnd.Failed, "The association has no device address")

    /** The companion dialog's activity result (MainActivity). On 33+ the association also arrives in the callback. */
    fun dialogResult(resultCode: Int, data: Intent?) {
        val p = pending ?: return
        val end = CompanionApi.end(resultCode)
        if (end != DialogEnd.Associated) {
            p.complete(Associated.Ended(end, reason(end)))
            return
        }
        guard(Unit) {
            if (CompanionApi.hasAssociationInfo(sdk)) {
                data?.getParcelableExtra(CompanionDeviceManager.EXTRA_ASSOCIATION, AssociationInfo::class.java)?.let { p.complete(created(it)) }
            } else {
                @Suppress("DEPRECATION")
                val device: Parcelable? = data?.getParcelableExtra(CompanionDeviceManager.EXTRA_DEVICE)
                val address = when (device) {
                    is ScanResult -> device.device.address
                    is BluetoothDevice -> device.address
                    else -> null
                }
                p.complete(address?.let { Associated.Ok(Association(null, it.uppercase())) } ?: Associated.Ended(DialogEnd.Failed, "The dialog returned no device"))
            }
        }
    }

    /** Removes the association with [address]; false when there was none or Android refused. */
    fun disassociate(address: String): Boolean = guard(false) {
        val m = cdm ?: return@guard false
        val found = associations().firstOrNull { CompanionApi.sameAddress(it.address, address) } ?: return@guard false
        val id = found.id
        if (id != null) {
            m.disassociate(id)
        } else {
            @Suppress("DEPRECATION")
            m.disassociate(found.address)
        }
        true
    }

    /**
     * Asks Android to bind the app's `CompanionDeviceService` whenever [address] is in BLE range (it scans for it while
     * Bluetooth or Bluetooth scanning is on), after a reboot too. False when it is not associated or Android refuses.
     */
    fun observe(address: String): Boolean = guard(false) {
        val m = cdm ?: return@guard false
        val found = associations().firstOrNull { CompanionApi.sameAddress(it.address, address) } ?: return@guard false
        val id = found.id
        if (CompanionApi.observesById(sdk) && id != null) {
            m.startObservingDevicePresence(ObservingDevicePresenceRequest.Builder().setAssociationId(id).build())
        } else {
            @Suppress("DEPRECATION")
            m.startObservingDevicePresence(found.address)
        }
        true
    }

    /** The app is exempt from battery optimisation (the association grants it with REQUEST_COMPANION_RUN_IN_BACKGROUND). */
    fun batteryUnrestricted(): Boolean = guard(false) {
        context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true
    }

    /**
     * The fallback (D50): Android's "stop optimising battery usage?" prompt (needs REQUEST_IGNORE_BATTERY_OPTIMIZATIONS),
     * or the list of apps where a phone lacks the prompt. Returns once the prompt closed; false when none could open.
     */
    suspend fun requestUnrestrictedBattery(): Boolean {
        val l = launcher ?: return false
        val prompt = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
        val list = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        val intent = listOf(prompt, list).firstOrNull { it.resolveActivity(context.packageManager) != null } ?: return false
        val done = CompletableDeferred<Unit>().also { batteryPending = it }
        val shown = guard(false) {
            l.settings(intent)
            true
        }
        if (shown) withTimeoutOrNull(DIALOG_TIMEOUT) { done.await() }
        batteryPending = null
        return shown
    }

    /** The battery prompt closed (MainActivity). */
    fun batteryResult() {
        batteryPending?.complete(Unit)
    }

    private fun filter(spec: FilterSpec): DeviceFilter<*> = when (spec) {
        is FilterSpec.LeAddress -> BluetoothLeDeviceFilter.Builder().setScanFilter(ScanFilter.Builder().setDeviceAddress(spec.address).build()).build()
        is FilterSpec.LeName -> BluetoothLeDeviceFilter.Builder().setNamePattern(Pattern.compile(spec.pattern)).build()
        is FilterSpec.BondedAddress -> BluetoothDeviceFilter.Builder().setAddress(spec.address).build()
    }

    private fun reason(end: DialogEnd): String = when (end) {
        DialogEnd.Declined -> "Not allowed in Android's dialog"
        DialogEnd.NotFound -> "Android's dialog did not find the device"
        DialogEnd.Failed -> "Android's dialog failed"
        DialogEnd.Associated -> "Allowed"
    }

    /**
     * Every CDM call may throw (SecurityException without the feature or permission, the checked
     * DeviceNotAssociatedException...). No block here suspends, so no CancellationException is swallowed.
     */
    private inline fun <T> guard(fallback: T, block: () -> T): T = try {
        block()
    } catch (e: Exception) {
        log("companion: ${e::class.simpleName}: ${e.message}")
        fallback
    }

    private companion object {
        val DIALOG_TIMEOUT = 3.minutes
    }
}
