package net.prototux.nothingeven.ui.graph.live

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.data.config.AppConfig
import net.prototux.nothingeven.core.data.firmware.FirmwarePackages
import net.prototux.nothingeven.core.data.firmware.StoredPackage
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.firmware.FirmwareInspector
import net.prototux.nothingeven.core.features.firmware.LinkQualityMonitor
import net.prototux.nothingeven.core.link.LinkMetric
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.firmware.AppRequestContext
import net.prototux.nothingeven.core.providers.firmware.FirmwareDeviceState
import net.prototux.nothingeven.core.providers.firmware.FirmwareDownloadGate
import net.prototux.nothingeven.core.providers.firmware.FirmwareHashes
import net.prototux.nothingeven.core.providers.firmware.Hmac
import net.prototux.nothingeven.ui.graph.AppSessions
import net.prototux.nothingeven.ui.graph.FirmwareBackend

/**
 * The firmware wiring both apps share (PLAN §5 P7): one package store, the link-quality monitor the live
 * glasses driver feeds ([linkQuality]: the app adds [LinkQualityMonitor.record] to `G2DriverConfig.metrics`), Even's check
 * and download behind [gate] (the app graph composes `gate.grant` into its `NetSettings`, D35), and the screen's
 * [backend]. The platform supplies the store, the crypto, the file picker and the simulator rig.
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
        even = LiveEvenFirmware(http, gate, packages, hashes, hmac, secrets, { AppRequestContext(platform, appVersion) }) {
            firmwareDeviceState(session.value)
        },
        ringUpdates = ringUpdates,
        scope = scope,
        log = log,
    )

    companion object {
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
