package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.data.config.AppConfig
import net.prototux.nothingeven.core.data.firmware.FirmwarePackages
import net.prototux.nothingeven.core.data.firmware.StoredPackage
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.firmware.FirmwareInspector
import net.prototux.nothingeven.core.features.firmware.FlashActivity
import net.prototux.nothingeven.core.features.firmware.LinkQualityMonitor
import net.prototux.nothingeven.core.link.LinkMetric
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.firmware.AppRequestContext
import net.prototux.nothingeven.core.providers.firmware.EvenFirmwareAccount
import net.prototux.nothingeven.core.providers.firmware.FirmwareDeviceState
import net.prototux.nothingeven.core.providers.firmware.FirmwareDownloadGate
import net.prototux.nothingeven.core.providers.firmware.FirmwareHashes
import net.prototux.nothingeven.core.providers.firmware.Hmac
import net.prototux.nothingeven.ui.graph.AppSessions
import net.prototux.nothingeven.ui.graph.FirmwareBackend
import net.prototux.nothingeven.ui.model.ProviderRef
import net.prototux.nothingeven.ui.model.SecretRef

/**
 * The firmware wiring both apps share (PLAN §5 P7): one package store, the link-quality monitor the live
 * glasses driver feeds ([linkQuality]: the app adds [LinkQualityMonitor.record] to `G2DriverConfig.metrics`), Even's check
 * and download behind [gate] (the app graph composes `gate.grant` into its `NetSettings`, D35) with the token and
 * signing key of the "Even account (firmware)" provider (D46), and the screen's [backend]. While an update runs (the
 * simulator rehearsal included) [flashing] is active; the app passes it to its sessions' feature host, which pauses
 * the other features meanwhile (D47). The platform supplies the store, the crypto, the file picker and the rig.
 */
class FirmwareGraph(
    packages: FirmwarePackages,
    inspector: FirmwareInspector,
    http: HttpFactory,
    val gate: FirmwareDownloadGate,
    secrets: SecretStore,
    hashes: FirmwareHashes,
    hmac: Hmac,
    /** `android` or `linux`, sent in Even's check (`AppRequestContext`). */
    platform: String,
    appVersion: String,
    config: StateFlow<AppConfig>,
    session: StateFlow<GlassesSession?>,
    sessions: AppSessions,
    val linkQuality: LinkQualityMonitor,
    /** One per app: also given to `featureSession(paused = flashing.active)`. */
    val flashing: FlashActivity,
    pickAndStore: (suspend () -> StoredPackage?)?,
    rig: (metrics: (LinkMetric) -> Unit) -> RehearsalRig,
    ringUpdates: Boolean,
    scope: CoroutineScope,
    log: (String) -> Unit,
) {
    val backend: FirmwareBackend = LiveFirmware(
        store = packages,
        inspector = inspector,
        session = session,
        activeSessions = { sessions.running.value.map { it.label } },
        linkQuality = linkQuality::assess,
        realFlashFlag = { config.value.firmware.realFlashEnabled },
        pickAndStore = pickAndStore,
        rig = rig,
        even = LiveEvenFirmware(http, gate, packages, hashes, hmac, { evenAccount(secrets, log) }, { AppRequestContext(platform, appVersion) }) {
            firmwareDeviceState(session.value)
        },
        flashing = flashing,
        ringUpdates = ringUpdates,
        scope = scope,
        log = log,
    )

    companion object {
        /** Where the Providers screen keeps the account's two secrets (`secretKey`, like every provider secret). */
        private val ACCOUNT = ProviderRef(EvenFirmwareAccount.name, EvenFirmwareAccount.DEFAULT_ID)

        /**
         * The account as the secret store holds it now. A store that cannot be read (keyring locked) reads as "not
         * entered", which the screen reports as missing; the reason is logged.
         */
        suspend fun evenAccount(secrets: SecretStore, log: (String) -> Unit = {}): EvenFirmwareAccount {
            suspend fun read(field: String): String? = try {
                secrets.get(secretKey(SecretRef(ACCOUNT, field)))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("firmware: the Even account's $field is unreadable (${e::class.simpleName})")
                null
            }
            return EvenFirmwareAccount.of(read(EvenFirmwareAccount.TOKEN), read(EvenFirmwareAccount.SIGN_KEY))
        }

        /** What Even's check is told about the user's devices: the versions they report (no serials are read yet). */
        fun firmwareDeviceState(session: GlassesSession?): FirmwareDeviceState {
            val glasses = session?.driver?.status?.value?.firmware.orEmpty()
            return FirmwareDeviceState(
                glassesLeftVersion = glasses[Lens.Left] ?: FirmwareDeviceState().glassesLeftVersion,
                glassesRightVersion = glasses[Lens.Right] ?: FirmwareDeviceState().glassesRightVersion,
                ringVersion = session?.ring?.status?.value?.firmware ?: FirmwareDeviceState().ringVersion,
            )
        }
    }
}
