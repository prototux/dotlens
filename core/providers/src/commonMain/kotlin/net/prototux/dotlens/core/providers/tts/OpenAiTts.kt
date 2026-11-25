package net.prototux.nothingeven.core.providers.tts

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.ConnectionTest
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderFactory
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.device.audio.PcmChunk
import net.prototux.nothingeven.core.providers.audio.pcmChunkOfLe
import net.prototux.nothingeven.core.providers.audio.Wav
import net.prototux.nothingeven.core.providers.http.OpenAiEndpoint
import net.prototux.nothingeven.core.providers.http.httpError
import net.prototux.nothingeven.core.providers.http.networkError
import net.prototux.nothingeven.core.providers.http.openAi
import net.prototux.nothingeven.core.providers.http.openAiEndpoint
import net.prototux.nothingeven.core.providers.http.openAiFields
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema
import kotlin.coroutines.cancellation.CancellationException

/**
 * [format] `pcm` = raw s16le at [pcmRate] (OpenAI documents 24 kHz; other servers may differ, so it is a
 * setting), `wav` = the rate is read from the header.
 */
data class OpenAiTtsConfig(
    val endpoint: OpenAiEndpoint,
    val voice: String,
    val format: String,
    val pcmRate: Int,
    val speed: Double,
)

/** `POST /v1/audio/speech` (OpenAI, Kokoro-FastAPI, speaches, openedai-speech...), streamed as it arrives. */
class OpenAiTts(private val cfg: OpenAiTtsConfig, private val http: HttpClient) : TtsProvider, ConnectionTest {
    private val target = cfg.endpoint.target

    override fun speak(text: String, o: TtsOptions): Flow<Speech> = flow {
        if (text.isBlank()) return@flow
        try {
            http.preparePost(cfg.endpoint.url("audio/speech")) {
                openAi(cfg.endpoint, streaming = true)
                contentType(ContentType.Application.Json)
                setBody(body(text, o))
            }.execute { response ->
                if (!response.status.isSuccess()) {
                    emit(Speech.Failed(response.httpError().error))
                } else {
                    stream(response.bodyAsChannel())
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emit(Speech.Failed(networkError(target, e)))
        }
    }

    /** Says "Test" and counts the audio. */
    override suspend fun testConnection(): ProviderResult<String> {
        var bytes = 0
        var rate = 0
        var failure: ProviderError? = null
        speak(PROBE_TEXT).collect {
            when (it) {
                is Speech.Audio -> { bytes += it.pcm.samples.size * 2; rate = it.pcm.sampleRate }
                is Speech.Failed -> failure = it.error
            }
        }
        failure?.let { return ProviderResult.Failed(it) }
        if (bytes == 0) return ProviderResult.Failed(ProviderError.BadResponse("$target: no audio"))
        return ProviderResult.Ok("${cfg.endpoint.model}/${cfg.voice}: ${bytes * MS_PER_S / (rate * 2)} ms of audio at $rate Hz")
    }

    private fun body(text: String, o: TtsOptions): String = buildJsonObject {
        put("model", cfg.endpoint.model)
        put("input", text)
        put("voice", o.voice ?: cfg.voice)
        put("response_format", cfg.format)
        put("speed", o.speed ?: cfg.speed)
    }.toString()

    private suspend fun FlowCollector<Speech>.stream(body: ByteReadChannel) {
        val pcm = PcmReader(if (cfg.format == "wav") null else Wav.Format(cfg.pcmRate, 1, 0))
        val buffer = ByteArray(READ_BYTES)
        while (true) {
            val n = body.readAvailable(buffer, 0, buffer.size)
            if (n < 0) break
            when (val out = pcm.feed(buffer.copyOf(n))) {
                is PcmReader.Out.Audio -> out.chunk?.let { emit(Speech.Audio(it)) }
                is PcmReader.Out.Bad -> { emit(Speech.Failed(ProviderError.BadResponse("$target: ${out.why}"))); return }
            }
        }
        if (!pcm.started) emit(Speech.Failed(ProviderError.BadResponse("$target: the audio ended inside the WAV header")))
    }

    private companion object {
        const val PROBE_TEXT = "Test."
        const val READ_BYTES = 8 * 1024
        const val MS_PER_S = 1000
    }
}

/**
 * Turns the body's byte stream into whole-sample [PcmChunk]s: waits for the WAV header when [known] is null,
 * and keeps an odd trailing byte (or a split stereo frame) for the next read. A trailing partial sample at the
 * very end is dropped.
 */
internal class PcmReader(private var known: Wav.Format?) {
    sealed interface Out {
        data class Audio(val chunk: PcmChunk?) : Out
        data class Bad(val why: String) : Out
    }

    private var pending = ByteArray(0)

    fun feed(bytes: ByteArray): Out {
        pending += bytes
        val format = known ?: when (val h = Wav.header(pending)) {
            is Wav.Header.NeedMore -> return Out.Audio(null)
            is Wav.Header.Invalid -> return Out.Bad(h.why)
            is Wav.Header.Found -> h.format.also {
                pending = pending.copyOfRange(it.dataOffset, pending.size)
                known = it
            }
        }
        val frame = 2 * format.channels
        val whole = pending.size - pending.size % frame
        if (whole == 0) return Out.Audio(null)
        val chunk = pcmChunkOfLe(pending.copyOfRange(0, whole), format.rate, format.channels)
        pending = pending.copyOfRange(whole, pending.size)
        return Out.Audio(chunk)
    }

    /** The format is known: raw PCM, or a WAV whose header was read. */
    val started: Boolean get() = known != null
}

object OpenAiTtsFactory : ProviderFactory<OpenAiTtsConfig, TtsProvider> {
    override val kind: ProviderKind<TtsProvider> = TtsProvider
    override val id = "openai"
    override val evenCloud = false

    /** OpenAI's documented rate for `response_format = pcm`. */
    private const val OPENAI_PCM_RATE = 24_000L

    override val schema = SettingsSchema(
        openAiFields(defaultModel = "tts-1") + listOf(
            SettingField("voice", SettingType.Text, "Voice", default = SettingValue.Text("alloy")),
            SettingField(
                "format", SettingType.Choice, "Audio format", default = SettingValue.Text("wav"),
                choices = listOf("wav", "pcm"), help = "wav carries its rate; pcm is raw audio at the rate below",
            ),
            SettingField(
                "pcm_rate", SettingType.Integer, "PCM rate (Hz)", default = SettingValue.Integer(OPENAI_PCM_RATE),
                range = 8_000.0..48_000.0,
            ),
            SettingField("speed", SettingType.Real, "Speed", default = SettingValue.Real(1.0), range = 0.25..4.0),
        ),
    )

    override fun config(values: SettingValues) = OpenAiTtsConfig(
        endpoint = values.openAiEndpoint(),
        voice = values.text("voice"),
        format = values.text("format"),
        pcmRate = values.int("pcm_rate").toInt(),
        speed = values.real("speed"),
    )

    override fun create(cfg: OpenAiTtsConfig, http: HttpFactory): TtsProvider =
        OpenAiTts(cfg, http.client(FeatureId("provider:tts/$id")) { install(HttpTimeout) })
}
