package net.prototux.nothingeven.core.data.debug

import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.data.SecretKeys
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.data.SecretStoreUnavailableException
import net.prototux.nothingeven.core.data.config.AppConfig
import net.prototux.nothingeven.core.data.config.EndpointConfig
import net.prototux.nothingeven.core.data.config.LapinConfig
import net.prototux.nothingeven.core.data.config.NotesConfig
import net.prototux.nothingeven.core.data.config.ProvidersConfig
import net.prototux.nothingeven.core.data.config.QuickListConfig
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.UnknownFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

class DebugBundleTest {
    private class MemorySecrets(val map: MutableMap<String, String> = mutableMapOf()) : SecretStore {
        override suspend fun get(key: String) = map[key]
        override suspend fun put(key: String, value: String) {
            map[key] = value
        }
        override suspend fun delete(key: String) {
            map.remove(key)
        }
    }

    private val at = Instant.parse("2026-11-22T10:15:30Z")

    /** A distinct, unguessable-looking value per secret key. */
    private fun secretFor(key: String) = "S3cret-${key.hashCode().toUInt()}-v"

    @Test
    fun noStoredSecretValueAppearsInAnyFileWhereverItWasLeaked() = runTest {
        val providerKey = "providers.terminal.even.token"
        val keys = DebugBundle.KNOWN_SECRET_KEYS + providerKey
        val store = MemorySecrets(keys.associateWith(::secretFor).toMutableMap())
        val llmKey = store.map.getValue(SecretKeys.LLM_API_KEY)
        val caldav = store.map.getValue(NotesConfig.CALDAV_PASSWORD)
        val token = store.map.getValue(providerKey)
        // Every secret pasted where it does not belong: URLs, a config value, the logs, the metrics.
        val config = AppConfig(
            llm = EndpointConfig(baseUrl = "https://me:$caldav@llm.lan/v1?api_key=$llmKey", model = "m"),
            lapin = LapinConfig(url = "wss://lapin.lan/v1/device?token=${store.map.getValue(SecretKeys.LAPIN_TOKEN)}"),
            notes = NotesConfig(caldavUrl = "https://dav.example/${store.map.getValue(QuickListConfig.CALDAV_PASSWORD)}/"),
            providers = ProvidersConfig(selected = listOf("terminal=even"), values = listOf("llm.openai.api_key=\"$llmKey\"")),
        )
        val report = DebugReport(
            createdAt = at,
            app = mapOf("version" to "0.1.0"),
            hardware = mapOf("left" to "2.4.1"),
            config = config,
            logs = keys.map { "auth with ${store.map.getValue(it)} failed" } + "Authorization: Bearer $token",
            linkMetricsJsonl = """{"note":"$token"}""".encodeToByteArray(),
        )
        val secrets = DebugBundle.secretValues(store, DebugBundle.secretKeys(config))
        val entries = DebugBundle.entries(report, secrets)
        assertEquals(setOf(DebugBundle.README, DebugBundle.REPORT, DebugBundle.CONFIG, DebugBundle.LOGS, DebugBundle.LINK_METRICS), entries.map { it.name }.toSet())
        for (e in entries) {
            for ((key, value) in store.map) assertFalse(value in e.text, "${e.name} leaks $key")
        }
        assertTrue("version" in entries.single { it.name == DebugBundle.REPORT }.text)
        assertTrue("[llm]" in entries.single { it.name == DebugBundle.CONFIG }.text, "the rest of the config is kept")
    }

    @Test
    fun aStoreThatCannotBeReadStopsTheBundle() = runTest {
        val locked = object : SecretStore {
            override suspend fun get(key: String): String? = null
            override suspend fun read(key: String): String? = throw SecretStoreUnavailableException("locked")
            override suspend fun put(key: String, value: String) = Unit
            override suspend fun delete(key: String) = Unit
        }
        assertFailsWith<SecretStoreUnavailableException> { DebugBundle.secretValues(locked, DebugBundle.KNOWN_SECRET_KEYS) }
    }

    @Test
    fun secretNamedKeysAndUrlCredentialsAreMaskedWhateverTheirValue() {
        val r = Redaction(emptyList())
        val toml = """
            [caldav]
            caldav_password = "hunter22"
            "api-key" = "abc"
            max_tokens = 512
            token = 'xyz'
            [providers]
            values = [
                "llm.openai.temperature=0.4",
                "terminal.even.token=\"tok-123\"",
            ]
        """.trimIndent()
        val out = r.text(r.config(toml))
        for (leak in listOf("hunter22", "\"abc\"", "xyz", "tok-123")) assertFalse(leak in out, "leaks $leak:\n$out")
        assertTrue("max_tokens = 512" in out)
        assertTrue("\"llm.openai.temperature=0.4\"" in out)
        assertEquals(
            "GET https://<redacted>@dav.example/x?q=1&token=<redacted> Bearer <redacted>",
            r.text("GET https://me:pw@dav.example/x?q=1&token=t0ps3cret Bearer eyJhbGciOi"),
        )
    }

    @Test
    fun aSecretIsMaskedAlsoWhereTomlOrJsonEscapedIt() {
        val pw = "pa\"ss\\word"
        val out = Redaction(listOf(pw)).text("raw $pw, escaped ${pw.replace("\\", "\\\\").replace("\"", "\\\"")}")
        assertEquals("raw <redacted>, escaped <redacted>", out)
    }

    @Test
    fun unknownFramesAreWrittenAsTheirLogLines() {
        val f = UnknownFrame(at, GlassesModel.G2, channel = 0x5402, command = 7, firmware = "2.4.1", raw = byteArrayOf(0xAA.toByte(), 0x01))
        val entry = DebugBundle.entries(DebugReport(at, mapOf(), unknownFrames = listOf(f)), emptyList()).single { it.name == DebugBundle.UNKNOWN_FRAMES }
        assertEquals("""{"at":"2026-11-22T10:15:30Z","model":"G2","channel":21506,"command":7,"firmware":"2.4.1","raw":"aa01"}""" + "\n", entry.text)
        assertEquals("nothingeven-debug-20261122T101530Z.zip", DebugBundle.fileName(at))
    }
}
