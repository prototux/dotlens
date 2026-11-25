package net.prototux.nothingeven.core.data.debug

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.prototux.nothingeven.core.data.SecretKeys
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.data.config.AppConfig
import net.prototux.nothingeven.core.data.config.ConfigToml
import net.prototux.nothingeven.core.data.config.NotesConfig
import net.prototux.nothingeven.core.data.config.QuickListConfig
import net.prototux.nothingeven.core.device.Capabilities
import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.RingStatus
import net.prototux.nothingeven.core.device.UnknownFrame
import kotlin.time.Instant

/**
 * What the user's "Export debug bundle" gathers (D43), each part collected by the app graph: [app] (name,
 * version, build), [device] (phone or desktop: model, OS), [hardware] (glasses model, firmware per lens, ring
 * firmware), the [config], the recent [logs] (the in-app log, oldest first), [unknownFrames] and the link
 * metrics as stored ([linkMetricsJsonl], JSON Lines). Null or empty parts are left out.
 */
class DebugReport(
    val createdAt: Instant,
    val app: Map<String, String>,
    val device: Map<String, String> = emptyMap(),
    val hardware: Map<String, String> = emptyMap(),
    val config: AppConfig? = null,
    val logs: List<String> = emptyList(),
    val unknownFrames: List<UnknownFrame> = emptyList(),
    val linkMetricsJsonl: ByteArray? = null,
    /** The opt-in frame trace (Settings > Console), JSON Lines; null when it was off. */
    val frameTraceJsonl: String? = null,
)

/** One file of the bundle. */
class DebugEntry(val name: String, val bytes: ByteArray) {
    val text: String get() = bytes.decodeToString()
}

/**
 * The debug bundle's files (D43). No secret leaves in it: every text file goes through [Redaction] with the
 * values of the secrets this app stores (read from the [SecretStore] by [secretValues]) masked wherever they
 * appear, and the config's secret-looking keys (`*_password`, `*_token`, `api_key`...) and URL credentials masked
 * whatever their value. The unknown frames are raw glasses traffic (hex); they can hold transcripts, which is why
 * the bundle is only made on the user's request and only saved where the user says (D23).
 */
object DebugBundle {
    const val README = "README.txt"
    const val REPORT = "report.json"
    const val CONFIG = "config.toml"
    const val LOGS = "logs.txt"
    const val UNKNOWN_FRAMES = "unknown-frames.jsonl"
    const val LINK_METRICS = "link-metrics.jsonl"
    const val FRAME_TRACE = "frame-trace.jsonl"

    /** Every secret key this app's own code names; provider secrets are added per [AppConfig] by [secretKeys]. */
    val KNOWN_SECRET_KEYS: List<String> = SecretKeys.ALL + listOf(QuickListConfig.CALDAV_PASSWORD, NotesConfig.CALDAV_PASSWORD)

    /** The usual secret fields of a provider (`providers.<kind>.<id>.<field>`, decision I48). */
    private val PROVIDER_SECRET_FIELDS = listOf("api_key", "token", "password", "secret")

    /**
     * The secret keys to mask for [config]: [KNOWN_SECRET_KEYS], each selected provider's usual secret fields and
     * the `<kind>.api_key` of its kind, plus [extra] (the app graph knows its providers' declared secret fields).
     */
    fun secretKeys(config: AppConfig?, extra: Collection<String> = emptyList()): Set<String> = buildSet {
        addAll(KNOWN_SECRET_KEYS)
        config?.providers?.selected.orEmpty().forEach { pick ->
            val kind = pick.substringBefore('=').trim()
            val id = pick.substringAfter('=', "").trim()
            if (kind.isEmpty() || id.isEmpty()) return@forEach
            add(SecretKeys.apiKey(kind))
            PROVIDER_SECRET_FIELDS.forEach { add("providers.$kind.$id.$it") }
        }
        addAll(extra)
    }

    /**
     * The stored values of [keys]. Throws [net.prototux.nothingeven.core.data.SecretStoreUnavailableException] when the store cannot be read (keyring
     * locked, Keystore broken): without the values nothing could be masked by value, so no bundle is made.
     */
    suspend fun secretValues(store: SecretStore, keys: Collection<String>): List<String> = keys.mapNotNull { store.read(it) }

    /** The bundle's files for [report], with [secrets] (stored secret values) masked in every text file. */
    fun entries(report: DebugReport, secrets: Collection<String>): List<DebugEntry> {
        val redact = Redaction(secrets)
        return buildList {
            add(text(README, readme(report), redact))
            add(text(REPORT, Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), summary(report)), redact))
            report.config?.let { add(text(CONFIG, redact.config(ConfigToml.encode(it)), redact)) }
            if (report.logs.isNotEmpty()) add(text(LOGS, report.logs.joinToString("\n", postfix = "\n"), redact))
            if (report.unknownFrames.isNotEmpty()) add(text(UNKNOWN_FRAMES, report.unknownFrames.joinToString("") { frameLine(it) + "\n" }, redact))
            report.linkMetricsJsonl?.takeIf { it.isNotEmpty() }?.let { add(text(LINK_METRICS, it.decodeToString(), redact)) }
            report.frameTraceJsonl?.takeIf { it.isNotEmpty() }?.let { add(text(FRAME_TRACE, it, redact)) }
        }
    }

    /** [DebugReport.hardware] from what the driver reports; unknown values are left out, never guessed. */
    fun hardware(caps: Capabilities?, status: GlassesStatus?, ring: RingStatus?): Map<String, String> = buildMap {
        caps?.let { put("glasses.model", it.model.name) }
        val firmware = caps?.firmware.orEmpty() + status?.firmware.orEmpty()
        firmware.forEach { (lens, v) -> put("glasses.firmware.${lens.name.lowercase()}", v) }
        status?.links?.forEach { (lens, state) -> put("glasses.link.${lens.name.lowercase()}", state.toString()) }
        status?.battery?.forEach { (lens, pct) -> put("glasses.battery.${lens.name.lowercase()}", "$pct%") }
        ring?.let { r ->
            put("ring.link", r.link.toString())
            r.firmware?.let { put("ring.firmware", it) }
            r.battery?.let { put("ring.battery", "$it%") }
        }
    }

    /** Suggested file name: `nothingeven-debug-<UTC stamp>.zip`. */
    fun fileName(at: Instant): String =
        "nothingeven-debug-" + at.toString().substringBefore('.').removeSuffix("Z").replace(":", "").replace("-", "") + "Z.zip"

    private fun text(name: String, content: String, redact: Redaction) = DebugEntry(name, redact.text(content).encodeToByteArray())

    private fun summary(r: DebugReport): JsonObject = buildJsonObject {
        put("created", r.createdAt.toString())
        put("app", r.app.toJson())
        put("device", r.device.toJson())
        put("hardware", r.hardware.toJson())
        put("log_lines", r.logs.size)
        put("unknown_frames", r.unknownFrames.size)
        put("link_metrics_bytes", r.linkMetricsJsonl?.size ?: 0)
        put("frame_trace_lines", r.frameTraceJsonl?.count { it == '\n' } ?: 0)
    }

    private fun Map<String, String>.toJson() = JsonObject(mapValues { JsonPrimitive(it.value) })

    /** One frame as the unknown-frame log writes it (`JsonlUnknownLog`): raw bytes in hex. */
    private fun frameLine(f: UnknownFrame): String = buildJsonObject {
        put("at", f.at.toString())
        put("model", f.model.name)
        put("channel", f.channel)
        f.command?.let { put("command", it) }
        f.firmware?.let { put("firmware", it) }
        put("raw", f.raw.joinToString("") { b -> (b.toInt() and 0xff).toString(16).padStart(2, '0') })
    }.toString()

    private fun readme(r: DebugReport) = """
        NothingEven debug bundle, made ${r.createdAt} at the user's request.

        $REPORT            app, phone/desktop and glasses versions; counts
        $CONFIG            config.toml, secrets removed (API keys and tokens are never in it; passwords,
                               tokens and URL credentials found in it anyway are masked as ${Redaction.MASK})
        $LOGS              the app's recent log lines, oldest first
        $UNKNOWN_FRAMES    frames from the glasses nobody decodes yet (raw hex; may hold transcripts)
        $LINK_METRICS      link metrics (JSON Lines, format v1)
        $FRAME_TRACE       only when the frame trace was on: the last frames to and from each lens (raw hex;
                               holds what the glasses showed, such as notification text)

        Every stored secret value is masked wherever it appears.
    """.trimIndent() + "\n"
}
