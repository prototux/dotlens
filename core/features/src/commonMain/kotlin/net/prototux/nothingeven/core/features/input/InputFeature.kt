package net.prototux.nothingeven.core.features.input

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import net.prototux.nothingeven.core.device.AiTrigger
import net.prototux.nothingeven.core.device.ForwardedInput
import net.prototux.nothingeven.core.device.GlassesEvent
import net.prototux.nothingeven.core.device.PortKey
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.SettingChange
import net.prototux.nothingeven.core.device.SettingsPort
import net.prototux.nothingeven.core.device.ShortcutConfig
import net.prototux.nothingeven.core.features.Feature
import net.prototux.nothingeven.core.features.FeatureContext
import net.prototux.nothingeven.core.net.FeatureId
import net.prototux.nothingeven.core.providers.settings.SettingsSchema

/** The last matrix sent and its result; [notes] say why the configured matrix was not sent. */
data class InputStatus(
    val result: PortResult? = null,
    val sent: List<ShortcutConfig> = emptyList(),
    val notes: List<String> = emptyList(),
)

/**
 * Both input layers (PLAN §2.1). (a) Keeps the firmware's shortcut matrix in line with the config: sent on every
 * connect, so after every revive, and again whenever the config changes. Unlike other settings it is sent even
 * when [SettingsPort.settings] already shows it, because the G2 never reports its shortcuts: that state is only
 * what this app last sent, and a factory reset or the official app changes the glasses behind it.
 * (b) [input] relays what the glasses forward (taps, list and text events, Even AI triggers, wear) to other
 * features. Gestures the firmware handles itself may never arrive; a feature must not depend on them.
 */
class InputFeature : Feature {
    override val id = ID
    override val requires: Set<PortKey<*>> = setOf(SettingsPort)
    override val settings: SettingsSchema = InputConfig.schema

    private val statusState = MutableStateFlow(InputStatus())
    val status: StateFlow<InputStatus> = statusState.asStateFlow()

    private val inputFlow = MutableSharedFlow<GlassesEvent>(extraBufferCapacity = INPUT_BUFFER)

    /** [ForwardedInput], [AiTrigger] and [GlassesEvent.Wear] while the glasses are connected; no replay. */
    val input: SharedFlow<GlassesEvent> = inputFlow.asSharedFlow()

    override suspend fun run(ctx: FeatureContext): Unit = coroutineScope {
        launch { ctx.events.filter { isInput(it) }.collect { inputFlow.emit(it) } }
        val port = ctx.port(SettingsPort) ?: return@coroutineScope
        // Per connection: the first matrix of every run is sent.
        var sent: SettingChange.Shortcuts? = null
        ctx.settings.collect { values ->
            val plan = InputConfig.plan(values, port.settings.value)
            val change = plan.change
            if (change == null || change == sent) {
                statusState.value = statusState.value.copy(notes = plan.notes)
                return@collect
            }
            val result = port.apply(change)
            if (result == PortResult.Ok) sent = change else ctx.log("input: shortcut matrix not applied: $result")
            statusState.value = InputStatus(result, change.shortcuts, plan.notes)
        }
    }

    private fun isInput(e: GlassesEvent): Boolean = e is ForwardedInput || e is AiTrigger || e is GlassesEvent.Wear

    companion object {
        val ID = FeatureId("input")

        /** Events beyond this wait for a slow collector, as the driver's own flow does. */
        const val INPUT_BUFFER = 64
    }
}
