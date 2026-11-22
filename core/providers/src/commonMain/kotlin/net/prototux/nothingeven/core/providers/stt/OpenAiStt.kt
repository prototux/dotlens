package net.prototux.nothingeven.core.providers.stt

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.ConnectionTest
import net.prototux.nothingeven.core.providers.ProviderError
import net.prototux.nothingeven.core.providers.ProviderFactory
import net.prototux.nothingeven.core.providers.ProviderKind
import net.prototux.nothingeven.core.providers.ProviderResult
import net.prototux.nothingeven.core.device.audio.Pcm16k
import net.prototux.nothingeven.core.providers.audio.leBytes
import net.prototux.nothingeven.core.providers.audio.silence
import net.prototux.nothingeven.core.providers.audio.Wav
import net.prototux.nothingeven.core.providers.http.OpenAiEndpoint
import net.prototux.nothingeven.core.providers.http.guarded
import net.prototux.nothingeven.core.providers.http.httpError
import net.prototux.nothingeven.core.providers.http.obj
import net.prototux.nothingeven.core.providers.http.openAi
import net.prototux.nothingeven.core.providers.http.openAiEndpoint
import net.prototux.nothingeven.core.providers.http.openAiFields
import net.prototux.nothingeven.core.providers.http.parseJson
import net.prototux.nothingeven.core.providers.http.str
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema

/** v1 `[stt]`: `language` "" = auto; `response_format` json | text | verbose_json (the last also gives the language). */
data class OpenAiSttConfig(
    val endpoint: OpenAiEndpoint,
    val language: String,
    val prompt: String,
    val responseFormat: String,
)

/**
 * `POST /v1/audio/transcriptions` with one WAV per utterance (multipart `file`, `model`, optional `language`
 * and `prompt`). Ported from evenapp v1 `backends/openai_compat.py` `SpeechToText`.
 */
class OpenAiStt(private val cfg: OpenAiSttConfig, private val http: HttpClient) : SttProvider, ConnectionTest {
    override suspend fun transcribe(utterance: Utterance, o: SttOptions): ProviderResult<Transcript> {
        val url = cfg.endpoint.url("audio/transcriptions")
        return guarded(cfg.endpoint.target) {
            val response = http.post(url) {
                openAi(cfg.endpoint)
                setBody(MultiPartFormDataContent(form(utterance.pcm, o)))
            }
            if (!response.status.isSuccess()) return@guarded response.httpError()
            parse(response.bodyAsText(), utterance.final)
        }
    }

    /** Half a second of silence: proves the URL, the key and the model; the text is usually empty. */
    override suspend fun testConnection(): ProviderResult<String> =
        when (val r = transcribe(Utterance(Pcm16k.silence(PROBE_MS)))) {
            is ProviderResult.Failed -> r
            is ProviderResult.Ok -> ProviderResult.Ok("${cfg.endpoint.model} answered on ${cfg.endpoint.target}")
        }

    private fun form(pcm: Pcm16k, o: SttOptions) = formData {
        append("model", cfg.endpoint.model)
        append("response_format", cfg.responseFormat)
        val language = o.language ?: cfg.language
        if (language.isNotBlank() && language != "auto") append("language", language)
        val prompt = o.prompt ?: cfg.prompt
        if (prompt.isNotBlank()) append("prompt", prompt)
        append(
            "file",
            Wav.encode(pcm.leBytes(), Pcm16k.SAMPLE_RATE),
            Headers.build {
                append(HttpHeaders.ContentType, "audio/wav")
                append(HttpHeaders.ContentDisposition, "filename=\"audio.wav\"")
            },
        )
    }

    private fun parse(body: String, final: Boolean): ProviderResult<Transcript> {
        if (cfg.responseFormat == "text") return ProviderResult.Ok(Transcript(body.trim(), final))
        val root = parseJson(body).obj()
        val text = root?.get("text").str()
            ?: return ProviderResult.Failed(ProviderError.BadResponse("${cfg.endpoint.target}: no text in the transcription"))
        return ProviderResult.Ok(Transcript(text.trim(), final, language = root?.get("language").str()))
    }

    private companion object {
        const val PROBE_MS = 500
    }
}

object OpenAiSttFactory : ProviderFactory<OpenAiSttConfig, SttProvider> {
    override val kind: ProviderKind<SttProvider> = SttProvider
    override val id = "openai"
    override val evenCloud = false
    override val schema = SettingsSchema(
        openAiFields(defaultModel = "whisper-1") + listOf(
            SettingField("language", SettingType.Text, "Language", default = SettingValue.Text(""), help = "Empty = detect"),
            SettingField("prompt", SettingType.Text, "Prompt", default = SettingValue.Text(""), help = "Names and words to expect"),
            SettingField(
                "response_format", SettingType.Choice, "Answer format", default = SettingValue.Text("json"),
                choices = listOf("json", "verbose_json", "text"),
            ),
        ),
    )

    override fun config(values: SettingValues) = OpenAiSttConfig(
        endpoint = values.openAiEndpoint(),
        language = values.text("language"),
        prompt = values.text("prompt"),
        responseFormat = values.text("response_format"),
    )

    override fun create(cfg: OpenAiSttConfig, http: HttpFactory): SttProvider =
        OpenAiStt(cfg, http.client(FeatureId("provider:stt/$id")) { install(HttpTimeout) })
}
