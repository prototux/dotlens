package net.prototux.nothingeven.core.providers.assistant.lapin

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import net.prototux.nothingeven.core.providers.assistant.DeviceTool
import net.prototux.nothingeven.core.device.audio.Pcm16k
import net.prototux.nothingeven.core.providers.audio.leBytes
import kotlin.time.Duration.Companion.seconds

/**
 * The lapin device protocol as evenapp v1 speaks it (`lapin/client.py`, `docs/LAPIN.md`; lapin's own PROTOCOL.md
 * is the reference). Timings are v1's; none is verified against a lapin server from this code.
 */
internal object LapinProtocol {
    const val VERSION = 1

    /** Binary frame tags: `0x01` + PCM up (16 kHz mono s16le), `0x02` + u32le stream id + PCM down. */
    const val AUDIO_UP: Byte = 0x01
    const val AUDIO_DOWN: Byte = 0x02
    const val AUDIO_DOWN_HEADER = 5

    /** 20 ms at 16 kHz: the low end of the 20-40 ms frames lapin's PROTOCOL.md asks for (P4 review). */
    const val MIC_FRAME_SAMPLES = Pcm16k.SAMPLE_RATE / 50

    /** Reconnect delays, capped, plus up to a quarter of jitter (v1 `BACKOFF`, lapin PROTOCOL.md §1). */
    val BACKOFF = listOf(1.seconds, 2.seconds, 5.seconds, 10.seconds)
    val OPEN_TIMEOUT = 5.seconds
    val HELLO_TIMEOUT = 10.seconds

    /** While pending, each message (or a ping-level silence) may take this long before we reconnect. */
    val APPROVAL_WAIT = 120.seconds
    val PING_INTERVAL = 20.seconds

    /** The server waits 20 s for a `tool_result`; we answer inside 18 (v1 `tools.call`). */
    val TOOL_BUDGET = 18.seconds

    /** A turn with no message for this long is given up (v1 `ask_and_wait`). */
    val TURN_IDLE = 90.seconds

    val PROBE_TIMEOUT = 8.seconds

    /** Reasons of a server `cancel` that need no notice (v1 `_on_message`). */
    val QUIET_CANCELS = setOf("button", "disconnected", "barge_in")
    val NOTHING_HEARD = setOf("no_speech", "empty")

    fun hello(cfg: LapinConfig, id: LapinIdentity, tools: List<DeviceTool>): JsonObject = buildJsonObject {
        put("type", "hello")
        put("protocol", VERSION)
        put("device_id", id.deviceId)
        put("token", id.token)
        put("kind", cfg.kind)
        put("name", cfg.name)
        put("room", cfg.room)
        put("owner", cfg.owner.trim().lowercase())
        put("version", cfg.clientVersion)
        putJsonObject("capabilities") {
            put("display", true)
            put("confirm_ui", cfg.confirmUi)
            putJsonObject("audio_in") {
                put("rate", Pcm16k.SAMPLE_RATE)
                put("channels", 1)
                put("format", "s16le")
            }
            if (cfg.playReplies) {
                putJsonObject("audio_out") {
                    putJsonArray("rates") { OUT_RATES.forEach { add(it) } }
                    putJsonArray("channels") { add(1); add(2) }
                    put("format", "s16le")
                }
            }
        }
        putJsonArray("tools") {
            if (cfg.tools) {
                tools.filter { cfg.onlyTools.isEmpty() || it.spec.name in cfg.onlyTools }.forEach { tool ->
                    addJsonObject {
                        put("name", tool.spec.name)
                        put("description", tool.spec.description)
                        put("parameters", tool.spec.parameters)
                        put("confirm", tool.confirm)
                        put("silent", tool.silent)
                    }
                }
            }
        }
    }

    private val OUT_RATES = listOf(16_000, 22_050, 24_000, 48_000)

    fun message(type: String, build: JsonObjectBuilder.() -> Unit = {}): String =
        buildJsonObject {
            put("type", type)
            build()
        }.toString()

    fun audioUp(pcm: Pcm16k): ByteArray = byteArrayOf(AUDIO_UP) + pcm.leBytes()
}
