package net.prototux.dotlens.desktop

import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import net.prototux.dotlens.core.data.config.EndpointConfig
import net.prototux.dotlens.core.data.config.EvenCloudConfig
import net.prototux.dotlens.core.data.config.FileConfigStore
import net.prototux.dotlens.core.data.config.UiConfig
import net.prototux.dotlens.ui.graph.Outcome

@OptIn(kotlin.io.path.ExperimentalPathApi::class)
class DesktopConfigTransferTest {
    private val dir: Path = createTempDirectory("dotlens-transfer")
    private val bundle = dir.resolve("export.zip")
    private val day = LocalDate.of(2026, 11, 22)

    @AfterTest
    fun cleanUp() = dir.deleteRecursively()

    @Test
    fun exportThenImportOnAnotherDeviceCarriesTheConfig() = runTest {
        val phone = FileConfigStore.open(dir.resolve("phone.toml"))
        phone.update { it.copy(ui = UiConfig(theme = "nothing")) }
        val picker = FakePicker(bundle)
        val exported = DesktopConfigTransfer(picker, phone, null) { day }.export()
        assertIs<Outcome.Ok>(exported)
        assertEquals(listOf("dotlens-config-2026-11-22.zip"), picker.suggested)
        assertTrue(Files.isRegularFile(bundle))

        val desktop = FileConfigStore.open(dir.resolve("desktop.toml"))
        val imported = assertIs<Outcome.Ok>(DesktopConfigTransfer(picker, desktop, null).import())
        assertEquals("nothing", desktop.config.value.ui.theme)
        assertTrue(imported.detail!!.contains("settings only"))
    }

    @Test
    fun anImportSaysWhichSecuritySettingsItKept() = runTest {
        val other = FileConfigStore.open(dir.resolve("other.toml"))
        other.update { it.copy(evenCloud = EvenCloudConfig(enabled = true)) }
        DesktopConfigTransfer(FakePicker(bundle), other, null).export()

        val here = FileConfigStore.open(dir.resolve("here.toml"))
        val imported = assertIs<Outcome.Ok>(DesktopConfigTransfer(FakePicker(bundle), here, null).import())
        assertEquals(false, here.config.value.evenCloud.enabled)
        assertTrue(imported.detail!!.contains("even_cloud.enabled stays false"), imported.detail)
    }

    @Test
    fun anImportListsTheServersTheFileAddsAndTheExportWarnsAboutPrivateLinks() = runTest {
        val other = FileConfigStore.open(dir.resolve("other.toml"))
        other.update { it.copy(llm = EndpointConfig("http://llm.other.example/v1", "m")) }
        val exported = assertIs<Outcome.Ok>(DesktopConfigTransfer(FakePicker(bundle), other, null).export())
        assertTrue(exported.detail!!.contains("private calendar and feed links are not in it"), exported.detail)

        val here = FileConfigStore.open(dir.resolve("here.toml"))
        val imported = assertIs<Outcome.Ok>(DesktopConfigTransfer(FakePicker(bundle), here, null).import())
        assertTrue(imported.detail!!.contains("llm.base_url: llm.other.example (was none)"), imported.detail)
        assertTrue(imported.detail!!.contains("does not keep the keys and passwords"), imported.detail)
    }

    @Test
    fun anImportKeepsACopyThatBringsTheOldSettingsBack() = runTest {
        val other = FileConfigStore.open(dir.resolve("other.toml"))
        other.update { it.copy(ui = UiConfig(theme = "nothing")) }
        DesktopConfigTransfer(FakePicker(bundle), other, null).export()

        val here = FileConfigStore.open(dir.resolve("here.toml"))
        here.update { it.copy(ui = UiConfig(theme = "even")) }
        val transfer = DesktopConfigTransfer(FakePicker(bundle), here, null, backups = dir.resolve("backups")) { day }
        val imported = assertIs<Outcome.Ok>(transfer.import())
        val copy = dir.resolve("backups/before-import-2026-11-22-1.zip")
        assertTrue(imported.detail!!.contains(copy.toString()), imported.detail)
        assertEquals("nothing", here.config.value.ui.theme)
        assertIs<Outcome.Ok>(DesktopConfigTransfer(FakePicker(copy), here, null).import())
        assertEquals("even", here.config.value.ui.theme)
    }

    @Test
    fun aClosedChooserChangesNothingAndIsNotAFailure() = runTest {
        val store = FileConfigStore.open(dir.resolve("c.toml"))
        val before = store.config.value
        val transfer = DesktopConfigTransfer(FakePicker(answer = null), store, null)
        assertEquals(DesktopConfigTransfer.CANCELLED, transfer.export())
        assertEquals(DesktopConfigTransfer.CANCELLED, transfer.import())
        assertEquals(before, store.config.value)
        assertEquals(false, Files.exists(dir.resolve("c.toml")))
    }

    @Test
    fun aMissingChooserOrABadFileIsReported() = runTest {
        val store = FileConfigStore.open(dir.resolve("c.toml"))
        assertIs<Outcome.Failed>(DesktopConfigTransfer(FakePicker(broken = true), store, null).export())
        Files.writeString(bundle, "not a zip")
        val refused = assertIs<Outcome.Failed>(DesktopConfigTransfer(FakePicker(bundle), store, null).import())
        assertTrue(refused.detail.startsWith("Not imported"), refused.detail)
    }
}
