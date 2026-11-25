package net.prototux.nothingeven.core.net

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Repository-wide rule: every connection goes through [HttpFactory] (PLAN §2, §2.4; decision D8). */
class ArchitectureTest {
    @Test
    fun noNetworkApiOutsideCoreNet() {
        val result = NetworkApiScanner.scan(repoRoot())
        assertTrue(
            result.violations.isEmpty(),
            result.violations.joinToString("\n", "Network APIs outside :core:net; use HttpFactory:\n"),
        )
    }

    @Test
    fun theScanCoversEveryModule() {
        val scanned = NetworkApiScanner.scan(repoRoot()).scanned
        for (module in listOf("core/link/", "core/device/", "device/g2/", "core/sim/", "core/data/", "platform/desktop/", "tools/cli/")) {
            assertTrue(scanned.any { it.startsWith(module) }, "no sources scanned in $module")
        }
        assertTrue(scanned.none { "/build/" in it || it.contains(Regex("/src/[^/]*[Tt]est")) }, "build or test files scanned")
    }

    @Test
    fun plantedViolationsAreFound() {
        val samples = listOf(
            "val c = HttpClient(CIO)",
            "val c = HttpClient { expectSuccess = true }",
            "val c: HttpClient = HttpClient{}",
            "val c = io.ktor.client.HttpClient",
            "import io.ktor.client.engine.cio.CIO",
            "import io.ktor.client.engine.mockito.X",
            "val c = HttpClient(MockEngineButReal)",
            "import java.net.URL",
            "val u = URL(\"https://api.evenrealities.com\")",
            "import java.net.HttpURLConnection",
            "val s = java.net.Socket(\"host\", 443)",
            "import java.net.*",
            "val a = InetAddress.getByName(host)",
            "import java.net.http.HttpClient",
            "import okhttp3.Request",
            "val ok = OkHttpClient()",
            "import retrofit2.Retrofit",
            "import android.webkit.WebView",
            "url.openStream().use { }",
        )
        for (line in samples) {
            assertTrue(NetworkApiScanner.scanText("core/features/src/commonMain/kotlin/X.kt", line).isNotEmpty(), line)
        }
    }

    @Test
    fun commentsExemptionsAndLookalikesPass() {
        val clean = """
            // HttpClient( in a line comment
            /* java.net.Socket in a block
               comment over lines HttpURLConnection */
            val endpoint = "https://example.org/v1" // URL( after a string
            val socket = bluetoothDevice.createL2capChannel(psm) as BluetoothSocket
            val config = HttpClientConfig<Nothing>()
            import io.ktor.client.HttpClient
            fun client(feature: FeatureId): HttpClient {
            private val http: HttpClient
            import java.net.URI
            import java.net.URLEncoder
            import io.ktor.client.engine.mock.MockEngine
            override fun client(feature: FeatureId, configure: HttpClientConfig<*>.() -> Unit) = HttpClient(MockEngine { respond("") }) { configure() }
        """.trimIndent()
        assertEquals(emptyList(), NetworkApiScanner.scanText("ui/src/commonMain/kotlin/X.kt", clean))
        val banned = "val c = HttpClient(OkHttp)"
        assertEquals(emptyList(), NetworkApiScanner.scanText("core/net/src/jvmAndroidMain/kotlin/X.kt", banned))
        assertEquals(emptyList(), NetworkApiScanner.scanText("platform/android/src/main/kotlin/net/x/ble/Gatt.kt", banned))
        assertTrue(NetworkApiScanner.scanText("platform/android/src/main/kotlin/net/x/audio/Mic.kt", banned).isNotEmpty())
    }

    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile && File(dir, "core/net").isDirectory) return dir
            dir = dir.parentFile
        }
        error("repository root not found above ${System.getProperty("user.dir")}")
    }
}
