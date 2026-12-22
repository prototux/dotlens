package net.prototux.dotlens.device.g2.ports

import kotlin.time.Duration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import net.prototux.dotlens.core.device.GlassesSettings
import net.prototux.dotlens.core.device.Hand
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.SettingChange
import net.prototux.dotlens.core.device.SettingsPort
import net.prototux.dotlens.core.link.BdAddr
import net.prototux.dotlens.device.g2.input.ShortcutPlan
import net.prototux.dotlens.device.g2.protocol.DeviceInfoReply
import net.prototux.dotlens.device.g2.protocol.ServiceTable
import net.prototux.dotlens.device.g2.protocol.SettingMessages
import net.prototux.dotlens.device.g2.transport.G2Request
import net.prototux.dotlens.device.g2.transport.G2Transport
import net.prototux.dotlens.device.g2.transport.toPortResult

/**
 * [SettingsPort] over g2_setting (SID 9). [settings] follows the glasses' device-info replies and their silent-mode
 * reports. [ring] is the paired R1, whose MAC goes with the dominant hand.
 */
class G2SettingsPort(
    private val transport: G2Transport,
    private val timeout: Duration,
    private val ring: () -> BdAddr? = { null },
) : SettingsPort {
    private val state = MutableStateFlow<GlassesSettings?>(null)
    override val settings: StateFlow<GlassesSettings?> = state.asStateFlow()

    /**
     * [SettingChange.Shortcuts] is [PortResult.Unsupported] when the firmware cannot express the list (see
     * [ShortcutPlan.of]); a non-empty list also sends its dominant hand first.
     */
    override suspend fun apply(change: SettingChange): PortResult {
        val messages = messagesFor(change) ?: return PortResult.Unsupported
        val result = sendAll(messages)
        // A partly applied change leaves the state alone; the next device-info reply corrects it.
        if (result == PortResult.Ok) state.update { (it ?: GlassesSettings()).with(change) }
        return result
    }

    /** The hand the ring is worn on. G2-only until [SettingChange] has a dominant-hand kind. */
    suspend fun setDominantHand(hand: Hand): PortResult = sendAll(listOf { id -> SettingMessages.dominantHand(id, hand, ring()) })

    private suspend fun sendAll(messages: List<(Int) -> ByteArray>): PortResult {
        for (build in messages) {
            val result = transport.send(G2Request(ServiceTable.G2_SETTING, timeout = timeout, build = build)).toPortResult()
            if (result != PortResult.Ok) return result
        }
        return PortResult.Ok
    }

    /**
     * One message per oneof member (2.4.1 schema). The order (switch before value) and whether a manual level
     * must follow an explicit auto-off are unverified on hardware.
     */
    private fun messagesFor(change: SettingChange): List<(Int) -> ByteArray>? = when (change) {
        is SettingChange.Brightness -> buildList {
            add { id -> SettingMessages.autoBrightness(id, change.auto) }
            if (!change.auto) add { id -> SettingMessages.brightnessLevel(id, change.level) }
        }
        is SettingChange.HeadUp -> listOf(
            { id -> SettingMessages.headUpSwitch(id, change.enabled) },
            { id -> SettingMessages.headUpAngle(id, change.angle) },
        )
        is SettingChange.WearDetection -> listOf { id -> SettingMessages.wearDetection(id, change.on) }
        is SettingChange.SilentMode -> listOf { id -> SettingMessages.silentMode(id, change.on) }
        is SettingChange.Shortcuts -> ShortcutPlan.of(change.shortcuts)?.let { plan ->
            buildList<(Int) -> ByteArray> {
                plan.dominantHand?.let { hand -> add { id -> SettingMessages.dominantHand(id, hand, ring()) } }
                add { id -> SettingMessages.shortcuts(id, plan.setting) }
            }
        }
        // The G1's.
        is SettingChange.DisplayPosition, is SettingChange.DoubleTap, is SettingChange.Language, is SettingChange.HeadLevel -> null
    }

    /**
     * The glasses report silent mode (`DeviceSendInfoToAPP.silentModeSwitch`, `09-01` cmd 3 f5), e.g. after the
     * wearer toggled the menu's silent-mode entry (266). That this report follows the toggle is unverified on hardware.
     */
    fun onSilentModeReport(on: Boolean) {
        state.update { (it ?: GlassesSettings()).copy(silentMode = on) }
    }

    /** Called by the driver for every device-info reply or notify. */
    fun onDeviceInfo(info: DeviceInfoReply) {
        state.update { old ->
            val s = old ?: GlassesSettings()
            s.copy(
                brightness = info.brightness ?: s.brightness,
                autoBrightness = info.autoBrightness ?: s.autoBrightness,
                headUpEnabled = info.headUpEnabled ?: s.headUpEnabled,
                headUpAngle = info.headUpAngle ?: s.headUpAngle,
                wearDetection = info.wearDetection ?: s.wearDetection,
                silentMode = info.silentMode ?: s.silentMode,
            )
        }
    }

    private fun GlassesSettings.with(change: SettingChange): GlassesSettings = when (change) {
        // With auto on, the level is not sent, so the stored level stays what the glasses last reported.
        is SettingChange.Brightness -> if (change.auto) {
            copy(autoBrightness = true)
        } else {
            copy(brightness = change.level.coerceIn(SettingMessages.BRIGHTNESS_RANGE), autoBrightness = false)
        }
        is SettingChange.HeadUp -> copy(
            headUpEnabled = change.enabled,
            headUpAngle = change.angle.coerceIn(SettingMessages.HEAD_UP_ANGLE_RANGE),
        )
        is SettingChange.WearDetection -> copy(wearDetection = change.on)
        is SettingChange.SilentMode -> copy(silentMode = change.on)
        is SettingChange.Shortcuts -> copy(shortcuts = change.shortcuts)
        is SettingChange.DisplayPosition, is SettingChange.DoubleTap, is SettingChange.Language, is SettingChange.HeadLevel -> this
    }
}
