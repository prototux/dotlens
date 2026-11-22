package net.prototux.nothingeven.ui.graph.live

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.data.SecretStore
import net.prototux.nothingeven.core.data.firmware.FirmwarePackages
import net.prototux.nothingeven.core.data.firmware.StoredPackage
import net.prototux.nothingeven.core.device.firmware.FirmwareFile
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.providers.firmware.FirmwareDeviceState
import net.prototux.nothingeven.core.providers.firmware.FirmwareDownloadGate
import net.prototux.nothingeven.core.providers.firmware.FirmwareHashes
import net.prototux.nothingeven.core.providers.firmware.FirmwareRequestContext
import net.prototux.nothingeven.ui.graph.EVEN_FIRMWARE_HOSTS
import net.prototux.nothingeven.ui.graph.EvenServersApproval
import net.prototux.nothingeven.ui.graph.FirmwareTarget
import net.prototux.nothingeven.ui.graph.Loaded
import net.prototux.nothingeven.ui.graph.Outcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Even's check without the token and signing key: says so plainly and sends nothing. */
class LiveEvenFirmwareTest {
    @Test
    fun withoutTheSecretsTheCheckSaysWhatIsMissingInPlainWordsAndSendsNothing() = runTest {
        val http = CountingHttp()
        val even = even(http)

        val failed = assertIs<Loaded.Failed>(even.check(FirmwareTarget.Glasses, EvenServersApproval(EVEN_FIRMWARE_HOSTS)))

        val text = failed.outcome.toString()
        assertFalse("SecretKeys" in text || "FIRMWARE_" in text, "no internal names: $text")
        assertTrue("Nothing was sent" in text, text)
        assertEquals(even.unavailable(), (failed.outcome as Outcome.Unsupported).detail, "the screen is told the same before asking")
        assertTrue("Even login token" in text && "signing key" in text, text)
        assertEquals(0, http.clients, "no client, so no request")
    }

    private fun even(http: HttpFactory) = LiveEvenFirmware(
        http = http,
        gate = FirmwareDownloadGate(),
        packages = NoPackages,
        hashes = NoHashes,
        hmac = { _, _ -> "sig" },
        secrets = NoSecrets,
        requestContext = { Context },
        devices = { FirmwareDeviceState() },
    )

    private class CountingHttp : HttpFactory {
        var clients = 0
        override fun client(feature: FeatureId, configure: HttpClientConfig<*>.() -> Unit): HttpClient {
            clients++
            error("no request may leave")
        }
    }

    private object NoSecrets : SecretStore {
        override suspend fun get(key: String): String? = null
        override suspend fun put(key: String, value: String) = error("read only")
        override suspend fun delete(key: String) = error("read only")
    }

    private object NoPackages : FirmwarePackages {
        override suspend fun add(name: String, bytes: ByteArray): StoredPackage = error("nothing is stored")
        override suspend fun list(): List<StoredPackage> = emptyList()
        override suspend fun read(id: String): FirmwareFile? = null
        override suspend fun delete(id: String) = Unit
    }

    private object NoHashes : FirmwareHashes {
        override fun md5(bytes: ByteArray) = error("unused")
        override fun sha256(bytes: ByteArray) = error("unused")
    }

    private object Context : FirmwareRequestContext {
        override val nonce = "00".repeat(16)
        override val requestId = "req"
        override val userAgent = "test"
        override val region: String? = null
        override fun commonHeader(state: FirmwareDeviceState) = ""
    }
}
