package net.prototux.nothingeven.core.providers.firmware

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.ScopedGrant

/** The feature id every firmware request is made under; nothing else uses it (decision D35). */
val FIRMWARE_FEATURE: FeatureId = FeatureId("firmware")

/**
 * Even's firmware hosts, the only ones the download gate ever opens (SP/apk/DELTA_2.3.2_2.4.1.md §6,
 * even_network_environment.dart, even_cdn_client.dart). The API host answers the version check; the CDN
 * hosts serve the firmware/DFU file with fall-back between them.
 */
object FirmwareHosts {
    /** `check_firmware` / `check_latest_firmware` (production `EvenEnvironment.release`). */
    const val API = "api2.evenreal.co"

    /** CDN candidates the official app downloads from, in its fall-back order. */
    val CDN: List<String> = listOf(
        "cdn-az.evenrealities.com",
        "cdn.evenreal.co",
        "cdn-az.even-realities.com",
    )

    /** Every host the gate may open for one confirmed download. */
    val ALL: Set<String> = (listOf(API) + CDN).toSet()
}

/**
 * The user's explicit, per-download confirmation (decision D35). The UI constructs one only after showing a
 * warning that names Even's servers (see [warningText]); the client refuses to download without it.
 *
 * It is a plain marker rather than a boolean so the confirmation cannot be forged by a stray `true`, and so
 * the call site must have gone through the warning that produced it.
 */
class FirmwareDownloadConfirmation internal constructor() {
    companion object {
        /**
         * Produces a confirmation. [accepted] must be the user's answer to a warning worded like [warningText];
         * when it is false, there is no confirmation and the download is refused.
         */
        fun fromUser(accepted: Boolean): FirmwareDownloadConfirmation? =
            if (accepted) FirmwareDownloadConfirmation() else null

        /** The exact warning the user must accept, naming the hosts that will be contacted. */
        fun warningText(): String =
            "This will contact Even Realities' servers (${FirmwareHosts.API} and their CDN) to check for and " +
                "download firmware, even though the Even cloud is turned off. No account data is sent beyond the " +
                "firmware check. Continue?"
    }
}

/**
 * Turns one [FirmwareDownloadConfirmation] into a [ScopedGrant] that is live only for the duration of a
 * single confirmed operation (decision D35). The app composes this gate's [grant] into the global
 * `NetSettings`, so the network policy opens the firmware hosts to [FIRMWARE_FEATURE] only while a download
 * is actually running, and only for those hosts.
 *
 * The [Mutex] serialises downloads: one confirmed firmware operation at a time, so a second confirmation
 * cannot widen or outlive the first one's grant.
 */
class FirmwareDownloadGate {
    private val _grant = MutableStateFlow<ScopedGrant?>(null)
    private val mutex = Mutex()

    /** The grant the network policy must honour right now, or null when no confirmed download is in flight. */
    val grant: StateFlow<ScopedGrant?> = _grant

    /**
     * Runs [block] with the firmware hosts opened to [FIRMWARE_FEATURE]. The grant is set before [block] and
     * always cleared after, so nothing reached outside the confirmed operation can use it. Returns null when
     * [confirmation] is null (no user confirmation): the caller must treat that as "refused".
     */
    suspend fun <T> withGrant(confirmation: FirmwareDownloadConfirmation?, block: suspend () -> T): T? {
        if (confirmation == null) return null
        return mutex.withLock {
            _grant.value = ScopedGrant(FIRMWARE_FEATURE, FirmwareHosts.ALL)
            try {
                block()
            } finally {
                _grant.value = null
            }
        }
    }
}
