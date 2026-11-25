package net.prototux.nothingeven.core.providers.firmware

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.fullPath
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.data.firmware.FirmwarePackages
import net.prototux.nothingeven.core.data.firmware.StoredPackage
import net.prototux.nothingeven.core.device.firmware.FirmwareDevice
import net.prototux.nothingeven.core.device.firmware.FirmwareFile
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.net.HttpFactory
import net.prototux.nothingeven.core.net.NetBlockedException
import net.prototux.nothingeven.core.net.NetPolicy
import net.prototux.nothingeven.core.net.NetSettings
import net.prototux.nothingeven.core.net.Verdict
import net.prototux.nothingeven.core.providers.ProviderResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class EvenFirmwareClientTest {
    private val gate = FirmwareDownloadGate()
    private val store = InMemoryStore()
    private val payload = "G2-FIRMWARE-BYTES".encodeToByteArray()
    private val sign = JdkFirmwareHashes.sha256(payload)

    private val info = DeviceOtaInfo(
        version = "1.6.5",
        fileSize = payload.size.toLong(),
        fileSign = sign,
        subPath = "/fw/g2/1.6.5.bin",
        mode = FirmwareUpdateMode.Optional,
    )

    /** A policy-backed factory: refuses a request the [NetPolicy] blocks, exactly as the real factory does. */
    private inner class PolicyMockHttp(private val policy: NetPolicy) : HttpFactory {
        val requested = mutableListOf<Url>()
        override fun client(feature: FeatureId, configure: HttpClientConfig<*>.() -> Unit): HttpClient =
            HttpClient(
                MockEngine { req ->
                    val verdict = policy.decide(req.url.host, feature, req.url.protocol.name == "https")
                    if (verdict != Verdict.Allow) throw NetBlockedException(req.url.host, feature, verdict)
                    requested += req.url
                    respondFor(req.url)
                },
            ) { configure() }

        private fun io.ktor.client.engine.mock.MockRequestHandleScope.respondFor(url: Url) = when {
            url.fullPath.startsWith("/v2/g/check") -> respond(
                """{"code":200,"msg":"ok","data":${infoJson()}}""",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/json"),
            )
            url.host in FirmwareHosts.CDN -> respond(
                ByteReadChannel(payload), HttpStatusCode.OK,
            )
            else -> respond("not found", HttpStatusCode.NotFound)
        }
    }

    private fun infoJson() =
        """{"version":"1.6.5","fileSize":${payload.size},"fileSign":"$sign","subPath":"/fw/g2/1.6.5.bin","mode":1}"""

    private fun client(http: HttpFactory, token: String? = "tok", signKey: String? = "k") = EvenFirmwareClient(
        http = http,
        gate = gate,
        store = store,
        hashes = JdkFirmwareHashes,
        credentials = FirmwareCredentials(token, signKey, JdkHmac),
        requestContext = { FixedContext },
    )

    private fun policy() = NetPolicy({ NetSettings(scopedGrant = gate.grant.value) }) { null }
    private fun accept() = FirmwareDownloadConfirmation.fromUser(true)
    private fun decline() = FirmwareDownloadConfirmation.fromUser(false)

    @Test
    fun checksAndDownloadsUnderConfirmation() = runTest {
        val http = PolicyMockHttp(policy())
        val c = client(http)
        val check = c.checkLatest(FirmwareDevice.Glasses, FirmwareDeviceState(), accept())
        val available = (check as ProviderResult.Ok).value as FirmwareCheck.Available
        assertEquals("1.6.5", available.info.version)

        val dl = c.download(FirmwareDevice.Glasses, available.info, accept())
        val pkg = (dl as ProviderResult.Ok).value
        assertTrue(pkg.verified)
        assertEquals(SignCheck.Matched("SHA-256"), pkg.sign)
        assertNull(pkg.unverified)
        assertEquals(payload.size.toLong(), pkg.size)
        assertEquals(sign, pkg.sha256)
        assertEquals(payload.toList(), store.read(pkg.stored.id)!!.bytes.toList())
        assertEquals("1.6.5.bin", pkg.stored.name)
        assertNull(gate.grant.value)
    }

    @Test
    fun withoutConfirmationNothingLeavesAndItIsRefused() = runTest {
        val http = PolicyMockHttp(policy())
        val c = client(http)
        val check = c.checkLatest(FirmwareDevice.Glasses, FirmwareDeviceState(), decline())
        assertTrue(check is ProviderResult.Failed)
        val dl = c.download(FirmwareDevice.Glasses, info, decline())
        assertTrue(dl is ProviderResult.Failed)
        assertTrue(http.requested.isEmpty(), "no request may leave without confirmation")
    }

    @Test
    fun theGrantNeverOpensANonFirmwareEvenHost() = runTest {
        // Point the client's API host at a non-firmware Even host: even under confirmation the policy blocks it.
        val http = PolicyMockHttp(policy())
        val c = EvenFirmwareClient(
            http = http, gate = gate, store = store, hashes = JdkFirmwareHashes,
            credentials = FirmwareCredentials("tok", "k", JdkHmac), requestContext = { FixedContext },
            apiHost = "api.evenrealities.com",
        )
        val check = c.checkLatest(FirmwareDevice.Glasses, FirmwareDeviceState(), accept())
        assertTrue(check is ProviderResult.Failed, "a non-firmware Even host must stay blocked")
        assertTrue(http.requested.isEmpty())
    }

    @Test
    fun aSizeMismatchIsRejected() = runTest {
        val http = PolicyMockHttp(policy())
        val c = client(http)
        val wrong = info.copy(fileSize = 999999)
        val dl = c.download(FirmwareDevice.Glasses, wrong, accept())
        assertTrue(dl is ProviderResult.Failed)
        assertTrue(store.list().isEmpty())
    }

    @Test
    fun aWrongFileSignIsRejected() = runTest {
        val http = PolicyMockHttp(policy())
        val c = client(http)
        val wrong = info.copy(fileSign = "0".repeat(64))
        val dl = c.download(FirmwareDevice.Glasses, wrong, accept())
        assertTrue(dl is ProviderResult.Failed)
    }

    @Test
    fun aDownloadThatNothingCanCheckIsRefusedAndNotStored() = runTest {
        val c = client(PolicyMockHttp(policy()))
        // No usable hash (absent, empty, not hex, odd length) and no size: there is nothing to compare the file with.
        for (sign in listOf(null, "", "not-hex-value", "abc123")) {
            val dl = c.download(FirmwareDevice.Glasses, info.copy(fileSign = sign, fileSize = 0), accept())
            assertTrue(dl is ProviderResult.Failed, "fileSign=$sign: $dl")
        }
        assertTrue(store.list().isEmpty(), "an unchecked file is not kept")
    }

    @Test
    fun aDownloadCheckedBySizeOnlyIsKeptButNotVerified() = runTest {
        val c = client(PolicyMockHttp(policy()))
        val dl = c.download(FirmwareDevice.Glasses, info.copy(fileSign = null), accept())
        val pkg = (dl as ProviderResult.Ok).value
        assertFalse(pkg.verified, "no hash was compared")
        assertEquals("Even gave no hash for the file", pkg.unverified)
        assertEquals(payload.toList(), store.read(pkg.stored.id)!!.bytes.toList())
    }

    /** CDN hosts that fail as [failures] says (an exception, or an HTTP status), the others serve [payload]. */
    private inner class FlakyCdn(private val failures: Map<String, () -> Any>) : HttpFactory {
        val requested = mutableListOf<String>()
        override fun client(feature: FeatureId, configure: HttpClientConfig<*>.() -> Unit): HttpClient =
            HttpClient(
                MockEngine { req ->
                    requested += req.url.host
                    when (val f = failures[req.url.host]?.invoke()) {
                        is Throwable -> throw f
                        is HttpStatusCode -> respond("", f)
                        else -> respond(ByteReadChannel(payload), HttpStatusCode.OK)
                    }
                },
            ) { configure() }
    }

    @Test
    fun theDownloadFallsBackToTheNextCdnHostWhenTheFirstCannotBeReached() = runTest {
        val first = FirmwareHosts.CDN[0]
        val second = FirmwareHosts.CDN[1]
        val failures = listOf<() -> Any>(
            { java.net.ConnectException("Connection refused") },
            { java.net.UnknownHostException(first) },
            { java.net.SocketTimeoutException("connect timed out") },
            { NetBlockedException(first, FIRMWARE_FEATURE, Verdict.BlockedEvenCloud) },
            { HttpStatusCode.ServiceUnavailable },
        )
        for (failure in failures) {
            val http = FlakyCdn(mapOf(first to failure))
            val dl = client(http).download(FirmwareDevice.Glasses, info, accept())
            assertTrue(dl is ProviderResult.Ok, "${failure()}: $dl")
            assertEquals(listOf(first, second), http.requested, "${failure()}")
        }
    }

    @Test
    fun whenNoCdnHostCanBeReachedTheLastReasonIsReported() = runTest {
        val http = FlakyCdn(FirmwareHosts.CDN.associateWith { { java.net.UnknownHostException("dns") } })
        val dl = client(http).download(FirmwareDevice.Glasses, info, accept())
        val failed = assertIs<ProviderResult.Failed>(dl)
        assertTrue(FirmwareHosts.CDN.last() in failed.error.message, failed.error.message)
        assertEquals(FirmwareHosts.CDN, http.requested)
        assertTrue(store.list().isEmpty())
    }

    @Test
    fun aFileThatArrivesWrongIsNotFetchedAgainFromAnotherHost() = runTest {
        val http = FlakyCdn(emptyMap())
        val dl = client(http).download(FirmwareDevice.Glasses, info.copy(fileSign = "0".repeat(64)), accept())
        assertTrue(dl is ProviderResult.Failed)
        assertEquals(listOf(FirmwareHosts.CDN[0]), http.requested, "every host serves the same file")
    }

    @Test
    fun missingSigningKeyIsReportedNotSent() = runTest {
        val http = PolicyMockHttp(policy())
        val c = client(http, signKey = null)
        val check = c.checkLatest(FirmwareDevice.Glasses, FirmwareDeviceState(), accept())
        val unknown = (check as ProviderResult.Ok).value as FirmwareCheck.SigningUnknown
        assertTrue(unknown.missing.any { it.contains("signing key") })
        assertTrue(http.requested.isEmpty())
    }

    @Test
    fun theRequestCarriesSignAuthvAndNonce() = runTest {
        val http = PolicyMockHttp(policy())
        client(http).checkLatest(FirmwareDevice.Glasses, FirmwareDeviceState(), accept())
        val q = http.requested.single().parameters
        assertEquals("2", q["authv"])
        assertFalse(q["nonce"].isNullOrBlank())
        assertFalse(q["sign"].isNullOrBlank())
        assertEquals("false", q["is_ring"])
    }

    private object FixedContext : FirmwareRequestContext {
        override val nonce = "00112233445566778899aabbccddeeff"
        override val requestId = "req-1"
        override val userAgent = "NothingEven/test"
        override val region: String? = "GLOBAL"
        override fun commonHeader(state: FirmwareDeviceState) =
            "ts=2026-11-22T00%3A00%3A00Z&verL=${state.glassesLeftVersion}&verR=${state.glassesRightVersion}"
    }

    /** The app's package store, in memory, keyed by SHA-256 like the file store. */
    private class InMemoryStore : FirmwarePackages {
        private val files = linkedMapOf<String, FirmwareFile>()

        override suspend fun add(name: String, bytes: ByteArray): StoredPackage {
            val id = JdkFirmwareHashes.sha256(bytes)
            files[id] = FirmwareFile(name, bytes, id, crc32 = 0, zipEntries = null)
            return stored(id)
        }

        override suspend fun list() = files.keys.map(::stored)
        override suspend fun read(id: String) = files[id]
        override suspend fun delete(id: String) {
            files.remove(id)
        }

        private fun stored(id: String) = files.getValue(id).let { StoredPackage(id, it.name, it.bytes.size.toLong(), Instant.fromEpochSeconds(0)) }
    }
}
