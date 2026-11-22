package net.prototux.nothingeven.core.features

import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.features.menu.MenuFeature
import net.prototux.nothingeven.core.device.MenuPort
import net.prototux.nothingeven.core.device.NativeApp
import net.prototux.nothingeven.core.providers.settings.SettingValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MenuFeatureTest {
    @Test
    fun theDefaultMenuIncludingSilentModeGoesOutOnEveryConnect() = runTest {
        val port = FakeMenu()
        val h = Harness(this, mapOf(MenuPort to port), MenuFeature())
        h.start()
        h.ready()
        assertEquals(listOf(MenuFeature.DEFAULT_ENTRIES), port.menus)
        assertTrue(NativeApp.SilentMode in port.menus.single())

        h.reconnect()
        assertEquals(2, port.menus.size)
    }

    @Test
    fun aChangedListIsPushedAndAnUnchangedOneIsNot() = runTest {
        val port = FakeMenu()
        val h = Harness(this, mapOf(MenuPort to port), MenuFeature())
        h.start()
        h.ready()
        val entries = listOf("even_ai", "teleprompt", "translate", "navigate", "conversate")
        h.config[MenuFeature.ID] = mapOf("entries" to SettingValue.TextList(entries))
        testScheduler.runCurrent()
        assertEquals(
            listOf(NativeApp.EvenAi, NativeApp.Teleprompt, NativeApp.Translate, NativeApp.Navigate, NativeApp.Conversate),
            port.menus.last(),
        )
        h.config[MenuFeature.ID] = mapOf("entries" to SettingValue.TextList(entries), "enabled" to SettingValue.Flag(true))
        testScheduler.runCurrent()
        assertEquals(2, port.menus.size)
    }

    @Test
    fun shortListsAreToppedUpToTheFirmwareMinimumWithoutDuplicates() {
        assertEquals(
            listOf(NativeApp.SilentMode, NativeApp.Dashboard, NativeApp.Notifications, NativeApp.EvenAi, NativeApp.Teleprompt),
            MenuFeature.plan(listOf("silent_mode", "silent_mode")),
        )
        assertEquals(MenuFeature.MIN_ENTRIES, MenuFeature.plan(emptyList()).size)
        assertEquals(NativeApp.entries.size, MenuFeature.plan(NativeApp.entries.map { it.configName() }).size)
    }
}
