package net.prototux.nothingeven

import android.content.Context
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.time.Clock
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.data.SecretStoreUnavailableException
import net.prototux.nothingeven.core.data.config.AppConfig
import net.prototux.nothingeven.core.data.debug.DebugBundle
import net.prototux.nothingeven.core.data.debug.DebugReport
import net.prototux.nothingeven.core.data.debug.DebugZip
import net.prototux.nothingeven.core.providers.ProviderRegistry
import net.prototux.nothingeven.platform.android.metrics.DownloadsExport
import net.prototux.nothingeven.platform.android.metrics.LinkMetricsFile
import net.prototux.nothingeven.ui.graph.Diagnostics
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.live.GlassesSession
import net.prototux.nothingeven.ui.graph.live.debugSecretValues

/**
 * The phone's "Export debug bundle" (D43): versions, the config without secrets, the recent log, unknown frames
 * and link metrics, zipped into the shared Downloads collection (no storage permission on API 29+).
 */
internal class AndroidDebugExport(
    private val app: Context,
    private val config: () -> AppConfig,
    private val secrets: SecretStore,
    private val registry: ProviderRegistry,
    private val session: () -> GlassesSession?,
    private val diagnostics: Diagnostics,
    private val metrics: LinkMetricsFile,
    /** The opt-in frame trace as JSON Lines, null when it was off. */
    private val frameTrace: () -> String? = { null },
    private val clock: Clock = Clock.System,
) {
    suspend fun save(): Outcome {
        val now = clock.now()
        val name = DebugBundle.fileName(now)
        return try {
            val cfg = config()
            val s = session()
            val report = DebugReport(
                createdAt = now,
                app = appInfo(),
                device = mapOf("os" to "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})", "model" to "${Build.MANUFACTURER} ${Build.MODEL}"),
                hardware = DebugBundle.hardware(s?.driver?.caps?.value, s?.driver?.status?.value, s?.ring?.status?.value),
                config = cfg,
                logs = diagnostics.log.value.map { "${it.at} ${it.text}" },
                unknownFrames = diagnostics.unknownFrames.value,
                linkMetricsJsonl = ByteArrayOutputStream().also { metrics.exportTo(it) }.toByteArray(),
                frameTraceJsonl = frameTrace(),
            )
            val entries = DebugBundle.entries(report, debugSecretValues(secrets, cfg, registry))
            DownloadsExport.save(app, name, DebugZip.MIME) { DebugZip.write(entries, it) }
            Outcome.Ok("Saved to Downloads as $name")
        } catch (e: SecretStoreUnavailableException) {
            Outcome.Failed("Debug bundle not made: the secret store cannot be read, so the secrets could not be masked (${e.message})")
        } catch (e: IOException) {
            Outcome.Failed("Debug bundle export failed: ${e.message}")
        }
    }

    private fun appInfo(): Map<String, String> {
        val info = app.packageManager.getPackageInfo(app.packageName, 0)
        return mapOf("name" to "NothingEven", "version" to (info.versionName ?: "?"), "build" to info.longVersionCode.toString(), "platform" to "android")
    }
}
