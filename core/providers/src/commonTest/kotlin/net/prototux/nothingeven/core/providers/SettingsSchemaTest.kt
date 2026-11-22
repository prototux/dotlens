package net.prototux.nothingeven.core.providers

import net.prototux.nothingeven.core.providers.settings.SchemaResult
import net.prototux.nothingeven.core.providers.settings.SettingError
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingValues
import net.prototux.nothingeven.core.providers.settings.SettingsSchema
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull

class SettingsSchemaTest {
    private val schema = SettingsSchema(
        listOf(
            SettingField("url", SettingType.Url, "Server", default = SettingValue.Text("https://example.org")),
            SettingField("lat", SettingType.Real, "Latitude", required = true, range = -90.0..90.0),
            SettingField("widgets", SettingType.TextList, "Widgets", choices = listOf("a", "b")),
            SettingField("level", SettingType.Integer, "Level"),
        ),
    )

    private fun valid(raw: Map<String, SettingValue>): SettingValues = assertIs<SchemaResult.Valid>(schema.resolve(raw)).values
    private fun errors(raw: Map<String, SettingValue>): List<String> =
        assertIs<SchemaResult.Invalid>(schema.resolve(raw)).errors.map { it.key }

    @Test
    fun defaultsApplyAndOptionalKeysStayAbsent() {
        val v = valid(mapOf("lat" to SettingValue.Real(48.8), "unknown" to SettingValue.Flag(true)))
        assertEquals("https://example.org", v.text("url"))
        assertNull(v.intOrNull("level"))
        assertFalse(v.has("unknown"))
        assertEquals(emptyList(), v.list("widgets"))
    }

    @Test
    fun anIntegerIsAcceptedAsAReal() {
        assertEquals(48.0, valid(mapOf("lat" to SettingValue.Integer(48))).real("lat"))
    }

    @Test
    fun requiredRangeTypeUrlAndChoicesAreChecked() {
        assertEquals(listOf("lat"), errors(emptyMap()))
        assertEquals(listOf("lat"), errors(mapOf("lat" to SettingValue.Real(91.0))))
        assertEquals(listOf("level"), errors(mapOf("lat" to SettingValue.Real(1.0), "level" to SettingValue.Text("x"))))
        assertEquals(listOf("url"), errors(mapOf("lat" to SettingValue.Real(1.0), "url" to SettingValue.Text("ftp://x"))))
        assertEquals(
            listOf("widgets"),
            errors(mapOf("lat" to SettingValue.Real(1.0), "widgets" to SettingValue.TextList(listOf("a", "zz")))),
        )
    }

    @Test
    fun crossFieldChecksRunOnResolvedValues() {
        val s = SettingsSchema(
            listOf(SettingField("a", SettingType.Text, "A"), SettingField("b", SettingType.Text, "B")),
            checks = listOf { v -> if (v.has("a") || v.has("b")) null else SettingError("a", "set a or b") },
        )
        assertIs<SchemaResult.Invalid>(s.resolve(emptyMap()))
        assertIs<SchemaResult.Valid>(s.resolve(mapOf("b" to SettingValue.Text("x"))))
    }

    @Test
    fun duplicateKeysAreRejected() {
        assertFailsWith<IllegalArgumentException> {
            SettingsSchema(listOf(SettingField("a", SettingType.Text, "A"), SettingField("a", SettingType.Flag, "A")))
        }
    }
}
