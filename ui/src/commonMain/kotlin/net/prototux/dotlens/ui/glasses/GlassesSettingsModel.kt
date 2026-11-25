package net.prototux.nothingeven.ui.glasses

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import net.prototux.nothingeven.core.device.GlassesSettings
import net.prototux.nothingeven.core.device.Hand
import net.prototux.nothingeven.core.device.SettingChange
import net.prototux.nothingeven.core.device.ShortcutAction
import net.prototux.nothingeven.ui.common.ActionStatus
import net.prototux.nothingeven.ui.common.ActionTracker
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.graph.Outcome
import net.prototux.nothingeven.ui.graph.toOutcome

data class GlassesSettingsUi(
    /** False until the glasses report their settings; the values below are then defaults. */
    val reported: Boolean = false,
    val brightness: Int = GlassesLimits.BRIGHTNESS_DEFAULT,
    val autoBrightness: Boolean = false,
    val headUpEnabled: Boolean = false,
    val headUpAngle: Int = GlassesLimits.HEAD_UP_DEFAULT,
    val wearDetection: Boolean = false,
    val silentMode: Boolean = false,
    val shortcuts: ShortcutMatrix = ShortcutMatrix.from(emptyList()),
    /** The matrix has edits not yet applied to the glasses. */
    val shortcutsEdited: Boolean = false,
    val actions: ActionStatus = ActionStatus(),
)

/**
 * The glasses' own settings: each change is sent at once (the firmware stores it). The shortcut matrix
 * is edited as a draft and sent with [applyShortcuts], since it rebinds every gesture at once.
 */
class GlassesSettingsModel(private val graph: AppGraph, scope: CoroutineScope) {
    private val actions = ActionTracker(scope)
    private val draft = MutableStateFlow<ShortcutMatrix?>(null)

    val state: StateFlow<GlassesSettingsUi> =
        combine(graph.devices.glassesSettings, draft, actions.status) { s, d, a -> toUi(s, d, a) }
            .stateIn(scope, SharingStarted.Eagerly, GlassesSettingsUi())

    fun setBrightness(level: Int, auto: Boolean) =
        send(BRIGHTNESS, SettingChange.Brightness(level.coerceIn(GlassesLimits.BRIGHTNESS_RANGE), auto))

    fun setHeadUp(enabled: Boolean, angle: Int) =
        send(HEAD_UP, SettingChange.HeadUp(enabled, angle.coerceIn(GlassesLimits.HEAD_UP_RANGE)))

    fun resetHeadUpAngle() = setHeadUp(state.value.headUpEnabled, GlassesLimits.HEAD_UP_DEFAULT)

    fun setWearDetection(on: Boolean) = send(WEAR_DETECTION, SettingChange.WearDetection(on))

    fun setSilentMode(on: Boolean) = send(SILENT_MODE, SettingChange.SilentMode(on))

    fun setShortcut(slot: ShortcutSlot, action: ShortcutAction) = draft.update { (it ?: current()).with(slot, action) }

    fun setDominantHand(hand: Hand) = draft.update { (it ?: current()).copy(dominantHand = hand) }

    fun revertShortcuts() {
        draft.value = null
    }

    fun applyShortcuts() {
        val matrix = draft.value ?: return
        actions.run(SHORTCUTS) {
            val outcome = graph.devices.applySetting(SettingChange.Shortcuts(matrix.toConfigs())).toOutcome()
            // Keep the draft on failure so nothing the user picked is lost; drop it only if still the same one.
            if (outcome is Outcome.Ok) draft.compareAndSet(matrix, null)
            outcome
        }
    }

    fun dismissNotice() = actions.dismiss()

    /** Latest wins: a slider released twice while the first value is still being sent ends on the second. */
    private fun send(name: String, change: SettingChange) =
        actions.runLatest(name) { graph.devices.applySetting(change).toOutcome() }

    private fun current(): ShortcutMatrix = ShortcutMatrix.from(graph.devices.glassesSettings.value?.shortcuts.orEmpty())

    private fun toUi(s: GlassesSettings?, d: ShortcutMatrix?, a: ActionStatus) = GlassesSettingsUi(
        reported = s != null,
        brightness = s?.brightness ?: GlassesLimits.BRIGHTNESS_DEFAULT,
        autoBrightness = s?.autoBrightness ?: false,
        headUpEnabled = s?.headUpEnabled ?: false,
        headUpAngle = s?.headUpAngle ?: GlassesLimits.HEAD_UP_DEFAULT,
        wearDetection = s?.wearDetection ?: false,
        silentMode = s?.silentMode ?: false,
        shortcuts = d ?: ShortcutMatrix.from(s?.shortcuts.orEmpty()),
        shortcutsEdited = d != null,
        actions = a,
    )

    companion object {
        const val BRIGHTNESS = "Brightness"
        const val HEAD_UP = "Head-up display"
        const val WEAR_DETECTION = "Wear detection"
        const val SILENT_MODE = "Silent mode"
        const val SHORTCUTS = "Shortcuts"
    }
}

/** Ranges the UI offers. The firmware's own ranges are unverified on hardware. */
object GlassesLimits {
    /** As :device:g2 `SettingMessages.BRIGHTNESS_RANGE` (v1 clamps). */
    val BRIGHTNESS_RANGE = 0..100
    const val BRIGHTNESS_DEFAULT = 50

    /** As :device:g2 `SettingMessages.HEAD_UP_ANGLE_RANGE`; the official app's arc is 0-60 (app-guidelines.md). */
    val HEAD_UP_RANGE = 0..60

    /** The official app's default and "Reset to default" value (v1 assets/even-ui/app-guidelines.md). */
    const val HEAD_UP_DEFAULT = 25
}
