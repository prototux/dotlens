package net.prototux.nothingeven.core.providers

import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.prototux.nothingeven.core.device.audio.Pcm16k
import net.prototux.nothingeven.core.providers.audio.leBytes
import net.prototux.nothingeven.core.providers.audio.silence
import net.prototux.nothingeven.core.providers.audio.Wav
import net.prototux.nothingeven.core.providers.http.OpenAiEndpoint
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.stt.OpenAiStt
import net.prototux.nothingeven.core.providers.stt.OpenAiSttConfig
import net.prototux.nothingeven.core.providers.stt.OpenAiSttFactory
import net.prototux.nothingeven.core.providers.stt.SttOptions
import net.prototux.nothingeven.core.providers.stt.Transcript
import net.prototux.nothingeven.core.providers.stt.Utterance
import net.prototux.nothingeven.core.providers.tts.OpenAiTts
import net.prototux.nothingeven.core.providers.tts.OpenAiTtsConfig
import net.prototux.nothingeven.core.providers.tts.Speech
import net.prototux.nothingeven.core.providers.tts.audio
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SpeechProvidersTest {
    private val endpoint = OpenAiEndpoint("http://stt.lan:8000", apiKey = "sk-test", model = "whisper-1")

    private fun stt(format: String = "json", language: String = "", http: MockHttp) =
        OpenAiStt(OpenAiSttConfig(endpoint, language, prompt = "", responseFormat = format), http.client("t"))

    @Test
    fun uploadsOneWavPerUtteranceWithModelLanguageAndBearer() = runTest {
        var form = ""
        var fileBytes = 0
        val http = MockHttp { request ->
            val body = request.body.toByteArray()
            form = body.decodeToString()
            fileBytes = body.size
            respondJson("""{"text":"  hello there "}""")
        }
        val pcm = Pcm16k(ShortArray(1600))
        val result = stt(language = "fr", http = http).transcribe(Utterance(pcm, final = false)).ok().value
        assertEquals(Transcript("hello there", final = false), result)
        val request = http.requests.single()
        assertEquals("http://stt.lan:8000/v1/audio/transcriptions", request.url.toString())
        assertEquals("Bearer sk-test", request.headers[HttpHeaders.Authorization])
        assertTrue(hasPart(form, "model") && "whisper-1" in form)
        assertTrue(hasPart(form, "language") && "\r\nfr\r\n" in form)
        assertTrue("filename=\"audio.wav\"" in form && "RIFF" in form)
        assertTrue(!hasPart(form, "prompt"), "an empty prompt is not sent")
        assertTrue(fileBytes > pcm.leBytes().size + Wav.HEADER_BYTES)
    }

    @Test
    fun aPerCallEmptyLanguageMeansDetect() = runTest {
        var form = ""
        val http = MockHttp { request -> form = request.body.toByteArray().decodeToString(); respondJson("""{"text":"x"}""") }
        stt(language = "fr", http = http).transcribe(Utterance(Pcm16k.silence(10)), SttOptions(language = "")).ok()
        assertTrue(!hasPart(form, "language"))
    }

    @Test
    fun verboseJsonGivesTheLanguageAndTextFormatIsTakenRaw() = runTest {
        val verbose = MockHttp { respondJson("""{"text":"bonjour","language":"french"}""") }
        assertEquals("french", stt("verbose_json", http = verbose).transcribe(Utterance(Pcm16k.silence(10))).ok().value.language)
        val text = MockHttp { respondText("bonjour\n") }
        assertEquals("bonjour", stt("text", http = text).transcribe(Utterance(Pcm16k.silence(10))).ok().value.text)
    }

    @Test
    fun aFailedUploadIsAResultAndTheStreamGoesOn() = runTest {
        var n = 0
        val http = MockHttp {
            n++
            if (n == 1) respondJson("""{"error":{"message":"bad key"}}""", HttpStatusCode.Unauthorized) else respondJson("""{"text":"ok"}""")
        }
        val results = stt(http = http).transcribe(flowOf(Utterance(Pcm16k.silence(10)), Utterance(Pcm16k.silence(10)))).toList()
        val error = assertIs<ProviderError.Http>(results[0].failed())
        assertEquals(401, error.status)
        assertTrue("bad key" in error.message)
        assertEquals("ok", results[1].ok().value.text)
    }

    @Test
    fun missingTextAndNetworkErrorsNeverLeakTheKey() = runTest {
        assertIs<ProviderError.BadResponse>(stt(http = MockHttp { respondJson("""{"segments":[]}""") }).transcribe(Utterance(Pcm16k.silence(10))).failed())
        val down = stt(http = MockHttp { throw kotlinx.io.IOException("connect to http://stt.lan:8000?key=sk-test failed") })
        val error = assertIs<ProviderError.Network>(down.transcribe(Utterance(Pcm16k.silence(10))).failed())
        assertTrue("sk-test" !in error.message, error.message)
    }

    @Test
    fun sttTestConnectionSendsHalfASecondOfSilence() = runTest {
        var bytes = 0
        val http = MockHttp { request -> bytes = request.body.toByteArray().size; respondJson("""{"text":""}""") }
        assertTrue("whisper-1" in stt(http = http).testConnection().ok().value)
        assertTrue(bytes > Pcm16k.silence(500).leBytes().size)
    }

    @Test
    fun sttFactoryDefaultsFollowV1() {
        val built = OpenAiSttFactory.build(mapOf("base_url" to text("http://stt.lan:8000")), MockHttp { respondJson("{}") })
        assertIs<BuildResult.Built<*>>(built)
        val invalid = assertIs<BuildResult.Invalid>(OpenAiSttFactory.build(emptyMap(), MockHttp { respondJson("{}") }))
        assertEquals(listOf("base_url"), invalid.errors.map { it.key })
    }

    private fun tts(format: String, http: MockHttp) =
        OpenAiTts(OpenAiTtsConfig(endpoint.copy(model = "tts-1"), voice = "alloy", format = format, pcmRate = 24_000, speed = 1.0), http.client("t"))

    @Test
    fun ttsSendsTheOpenAiBodyAndStreamsRawPcm() = runTest {
        var body = ""
        val http = MockHttp { request ->
            body = (request.body as TextContent).text
            respond(byteArrayOf(1, 2, 3, 4, 5), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "audio/pcm"))
        }
        val speech = tts("pcm", http).speak("Hello").toList()
        val json = Json.parseToJsonElement(body).jsonObject
        assertEquals("tts-1", json["model"]!!.jsonPrimitive.content)
        assertEquals("Hello", json["input"]!!.jsonPrimitive.content)
        assertEquals("alloy", json["voice"]!!.jsonPrimitive.content)
        assertEquals("pcm", json["response_format"]!!.jsonPrimitive.content)
        assertEquals("http://stt.lan:8000/v1/audio/speech", http.requests.single().url.toString())
        val audio = assertIs<Speech.Audio>(speech.single()).pcm
        assertEquals(24_000, audio.sampleRate)
        assertContentEquals(byteArrayOf(1, 2, 3, 4), audio.leBytes(), "the odd trailing byte is not half a sample")
    }

    @Test
    fun ttsReadsTheRateFromAWavAnswer() = runTest {
        val wav = Wav.encode(byteArrayOf(9, 9, 8, 8), 22_050)
        val http = MockHttp { respond(wav, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "audio/wav")) }
        val chunks = tts("wav", http).speak("Hi").audio().toList()
        assertEquals(22_050, chunks.single().sampleRate)
        assertContentEquals(byteArrayOf(9, 9, 8, 8), chunks.single().leBytes())
    }

    @Test
    fun ttsFailuresEndTheStreamAndBlankTextSendsNothing() = runTest {
        val http = MockHttp { respondJson("""{"error":"no such voice"}""", HttpStatusCode.BadRequest) }
        val failed = assertIs<Speech.Failed>(tts("wav", http).speak("Hi").toList().single())
        assertEquals(400, (failed.error as ProviderError.Http).status)
        var heard: ProviderError? = null
        assertEquals(emptyList(), tts("wav", http).speak("Hi").audio { heard = it }.toList())
        assertIs<ProviderError.Http>(heard)
        val calls = http.requests.size
        assertEquals(emptyList(), tts("wav", http).speak("  ").toList())
        assertEquals(calls, http.requests.size)
        val notWav = MockHttp { respond("<html>", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/html")) }
        assertIs<Speech.Failed>(tts("wav", notWav).speak("Hi").toList().single())
    }

    @Test
    fun ttsTestConnectionCountsTheAudio() = runTest {
        val http = MockHttp { respond(ByteArray(4_800), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "audio/pcm")) }
        assertEquals("tts-1/alloy: 100 ms of audio at 24000 Hz", tts("pcm", http).testConnection().ok().value)
        val empty = MockHttp { respond(ByteArray(0), HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "audio/pcm")) }
        assertIs<ProviderError.BadResponse>(tts("pcm", empty).testConnection().failed())
    }

    private fun text(s: String) = SettingValue.Text(s)

    /** Ktor quotes a part name only when it needs to. */
    private fun hasPart(form: String, name: String) = Regex("name=\"?$name\"?[;\r]").containsMatchIn(form)
}
