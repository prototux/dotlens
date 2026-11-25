package net.prototux.nothingeven.core.features.menu

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import net.prototux.nothingeven.core.device.PortKey
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.features.Feature
import net.prototux.nothingeven.core.features.FeatureContext
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.features.configName
import net.prototux.nothingeven.core.features.configNames
import net.prototux.nothingeven.core.features.fromConfigName
import net.prototux.nothingeven.core.device.MenuPort
import net.prototux.nothingeven.core.device.NativeApp
import net.prototux.nothingeven.core.device.plugins.HubMenuEntry
import net.prototux.nothingeven.core.providers.settings.SettingField
import net.prototux.nothingeven.core.providers.settings.SettingType
import net.prototux.nothingeven.core.providers.settings.SettingValue
import net.prototux.nothingeven.core.providers.settings.SettingsSchema

data class MenuStatus(val pushed: List<NativeApp> = emptyList(), val result: PortResult? = null)

/**
 * The glasses' app menu: the firmware draws its own launcher; we push which built-in apps it lists, in order,
 * including the Silent-mode toggle. Pushed on every connect (the G2 keeps it in flash, but the official app
 * may have replaced it) and whenever the setting changes. [hubEntries] (our plugins) follow the built-ins.
 */
class MenuFeature(private val hubEntries: () -> List<HubMenuEntry> = { emptyList() }) : Feature {
    override val id = ID
    override val requires: Set<PortKey<*>> = setOf(MenuPort)
    override val settings = SettingsSchema(
        listOf(
            Feature.enabledField(default = true),
            SettingField(
                ENTRIES, SettingType.TextList, "Menu entries",
                default = SettingValue.TextList(DEFAULT_ENTRIES.map { it.configName() }),
                choices = configNames<NativeApp>(),
            ),
        ),
    )

    private val statusState = MutableStateFlow(MenuStatus())
    val status: StateFlow<MenuStatus> = statusState.asStateFlow()

    override suspend fun run(ctx: FeatureContext) {
        val port = ctx.port(MenuPort) ?: return
        ctx.settings.map { plan(it.list(ENTRIES)) }.distinctUntilChanged().collect { apps ->
            val r = port.setMenu(apps, hubEntries())
            if (r != PortResult.Ok) ctx.log("menu: not set: $r")
            statusState.value = MenuStatus(apps, r)
        }
    }

    companion object {
        val ID = FeatureId("menu")
        const val ENTRIES = "entries"

        /** G2 firmware limits: 5 to 10 entries (`PROTOCOL_NATIVE.md` §3.1, verified in v1). */
        const val MIN_ENTRIES = 5
        const val MAX_ENTRIES = 10

        /** Every built-in except Terminal, whose agent (lapin) arrives in P5. */
        val DEFAULT_ENTRIES = listOf(
            NativeApp.Dashboard, NativeApp.Notifications, NativeApp.EvenAi, NativeApp.Teleprompt,
            NativeApp.Translate, NativeApp.Conversate, NativeApp.Navigate, NativeApp.SilentMode,
        )

        /** The user's order without duplicates, topped up from [DEFAULT_ENTRIES] to the firmware minimum. */
        fun plan(names: List<String>): List<NativeApp> {
            val chosen = names.mapNotNull { fromConfigName<NativeApp>(it) }.distinct()
            val padding = (DEFAULT_ENTRIES + NativeApp.entries).distinct().filterNot { it in chosen }
            return (chosen + padding.take((MIN_ENTRIES - chosen.size).coerceAtLeast(0))).take(MAX_ENTRIES)
        }
    }
}
