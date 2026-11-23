package net.prototux.nothingeven

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Guards on the manifest and its XML resources, read as source (Gradle runs unit tests from the module directory). */
class ManifestTest {
    private val main = File("src/main")

    private fun xml(path: String): Element {
        val file = File(main, path)
        assertTrue(file.isFile, "run from the module directory: $file")
        return DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(file).documentElement
    }

    private fun Element.children(tag: String): List<Element> =
        (0 until childNodes.length).map { childNodes.item(it) }.filterIsInstance<Element>().filter { it.tagName == tag }

    private fun Element.android(name: String): String = getAttributeNS(ANDROID, name)

    @Test
    fun plainHttpIsLeftToTheNetPolicyAndUserCasAreTrusted() {
        // D51: without this config, targetSdk 28+ refuses every http:// request before NetPolicy (D9) is asked.
        val application = xml("AndroidManifest.xml").children("application").single()
        assertEquals("@xml/network_security_config", application.android("networkSecurityConfig"))
        val base = xml("res/xml/network_security_config.xml").children("base-config").single()
        assertEquals("true", base.getAttribute("cleartextTrafficPermitted"))
        val anchors = base.children("trust-anchors").single().children("certificates").map { it.getAttribute("src") }
        assertEquals(setOf("system", "user"), anchors.toSet())
    }

    @Test
    fun thePresenceServiceIsBoundOnlyByTheSystemAndTheCompanionPermissionsAreDeclared() {
        // D50: only the system holds BIND_COMPANION_DEVICE_SERVICE; the companion permissions are install-time ones.
        val manifest = xml("AndroidManifest.xml")
        val service = manifest.children("application").single().children("service")
            .single { it.android("name") == ".service.GlassesPresenceService" }
        assertEquals("android.permission.BIND_COMPANION_DEVICE_SERVICE", service.android("permission"))
        assertEquals("true", service.android("exported"))
        val actions = service.children("intent-filter").flatMap { it.children("action") }.map { it.android("name") }
        assertEquals(listOf("android.companion.CompanionDeviceService"), actions)

        val permissions = manifest.children("uses-permission").map { it.android("name") }.toSet()
        for (p in listOf("REQUEST_COMPANION_RUN_IN_BACKGROUND", "REQUEST_COMPANION_START_FOREGROUND_SERVICES_FROM_BACKGROUND", "REQUEST_OBSERVE_COMPANION_DEVICE_PRESENCE", "REQUEST_IGNORE_BATTERY_OPTIMIZATIONS")) {
            assertTrue("android.permission.$p" in permissions, p)
        }
        // No device profile and its role grants (D50 report): no REQUEST_COMPANION_PROFILE_* permission.
        assertTrue(permissions.none { "REQUEST_COMPANION_PROFILE" in it })
        val feature = manifest.children("uses-feature").single { it.android("name") == "android.software.companion_device_setup" }
        assertEquals("false", feature.android("required"), "the app still installs, with the battery fallback")
    }

    private companion object {
        const val ANDROID = "http://schemas.android.com/apk/res/android"
    }
}
