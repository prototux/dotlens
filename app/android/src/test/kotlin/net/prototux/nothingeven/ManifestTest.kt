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

    private companion object {
        const val ANDROID = "http://schemas.android.com/apk/res/android"
    }
}
