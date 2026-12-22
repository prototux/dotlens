package net.prototux.dotlens.device.g1.ports

import kotlin.concurrent.Volatile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import net.prototux.dotlens.core.device.DoubleTapAction
import net.prototux.dotlens.core.device.GlassesSettings
import net.prototux.dotlens.core.device.HeadLevelStep
import net.prototux.dotlens.core.device.Lens
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.SettingChange
import net.prototux.dotlens.core.device.SettingsPort
import net.prototux.dotlens.device.g1.G1Frames
import net.prototux.dotlens.device.g1.G1Inbound
import net.prototux.dotlens.device.g1.G1Op
import net.prototux.dotlens.device.g1.G1Screens
import net.prototux.dotlens.device.g1.G1Transport

/** The G1's own settings. It answers "ok" to nearly everything, so what can be read back is read back. */
internal class G1SettingsPort(private val transport: G1Transport, private val screens: G1Screens) : SettingsPort {
    private val state = MutableStateFlow<GlassesSettings?>(null)
    override val settings: StateFlow<GlassesSettings?> = state.asStateFlow()

    /** The wearer is being asked to look straight ahead and tap. */
    val levelling: Boolean get() = state.value?.levelling == true

    /** The second number of the head-up angle; its meaning is unknown, so it is kept as found. */
    @Volatile
    private var angleLevel = 1

    override suspend fun apply(change: SettingChange): PortResult = when (change) {
        is SettingChange.Brightness -> {
            val level = (change.level.coerceIn(0, FULL) * BRIGHTEST + FULL / 2) / FULL
            right(G1Frames.bytes(G1Op.BRIGHTNESS, level, if (change.auto) 1 else 0))
                .then { it.copy(brightness = change.level, autoBrightness = change.auto) }
        }
        is SettingChange.HeadUp -> headUp(change)
        is SettingChange.WearDetection -> transport.both(G1Frames.bytes(G1Op.WEAR_DETECTION, if (change.on) 1 else 0))
            .then { it.copy(wearDetection = change.on) }
        is SettingChange.SilentMode -> silent(change.on)
        is SettingChange.DisplayPosition -> {
            val frame = byteArrayOf(if (change.preview) 1 else 0, change.height.coerceIn(HEIGHTS).toByte(), change.depth.coerceIn(DEPTHS).toByte())
            right(setting(POSITION, frame)).let { r -> if (change.preview) r else r.then { it.copy(displayHeight = change.height, displayDepth = change.depth) } }
        }
        is SettingChange.DoubleTap -> transport.both(setting(DOUBLE_TAP, G1Frames.bytes(DOUBLE_TAPS.indexOf(change.action))))
            .then { it.copy(doubleTap = change.action) }
        is SettingChange.Language -> LANGUAGES.indexOf(change.code.lowercase().substringBefore('-')).let { i ->
            if (i < 0) PortResult.Unsupported else transport.both(G1Frames.framed(G1Op.LANGUAGE, transport.seq(), 0x01, G1Frames.bytes(i + 1)))
        }
        is SettingChange.HeadLevel -> level(change.step)
        // The touch bars are fixed, but for the double tap.
        is SettingChange.Shortcuts -> PortResult.Unsupported
    }

    /** What the glasses have; fields they do not answer for keep their last value. */
    suspend fun read() {
        val brightness = ask(G1Frames.bytes(G1Op.GET_BRIGHTNESS))
        val angle = ask(G1Frames.bytes(G1Op.GET_HEAD_UP_ANGLE))
        val headUp = ask(G1Frames.framed(G1Op.HEAD_UP_ACTION, transport.seq(), 0x04, G1Frames.bytes(0)))
        val wear = ask(G1Frames.bytes(G1Op.GET_WEAR_DETECTION))
        val position = ask(G1Frames.bytes(G1Op.GET_DISPLAY))
        val doubleTap = ask(G1Frames.bytes(G1Op.GET_SETTING, DOUBLE_TAP))
        val mode = ask(G1Frames.bytes(G1Op.GET_MODE))
        angle?.let { angleLevel = it[3] }
        mode?.let { screens.silent = it[2] == SILENT }
        change { s ->
            s.copy(
                brightness = brightness?.let { (it[2] * FULL + BRIGHTEST / 2) / BRIGHTEST } ?: s.brightness,
                autoBrightness = brightness?.let { it[3] == 1 } ?: s.autoBrightness,
                headUpEnabled = headUp?.let { it[5] == 0 } ?: s.headUpEnabled,
                headUpAngle = angle?.get(2) ?: s.headUpAngle,
                wearDetection = wear?.let { it[2] == 1 } ?: s.wearDetection,
                silentMode = mode?.let { it[2] == SILENT } ?: s.silentMode,
                displayHeight = position?.get(2)?.coerceIn(HEIGHTS) ?: s.displayHeight,
                displayDepth = position?.get(3)?.coerceIn(DEPTHS) ?: s.displayDepth,
                doubleTap = doubleTap?.takeIf { it[2] == G1Op.ACK_OK }?.let { DOUBLE_TAPS.getOrNull(it[3]) } ?: s.doubleTap,
            )
        }
    }

    /** The wearer changed it on the glasses (three taps). */
    fun silenced(on: Boolean) {
        screens.silent = on
        change { it.copy(silentMode = on) }
    }

    fun autoBrightness(on: Boolean) = change { it.copy(autoBrightness = on) }

    fun disconnected() = change { it.copy(levelling = false) }

    private suspend fun headUp(c: SettingChange.HeadUp): PortResult {
        val angle = right(G1Frames.bytes(G1Op.HEAD_UP_ANGLE, c.angle.coerceIn(ANGLES), angleLevel))
        if (angle != PortResult.Ok) return angle
        val length = 6
        return transport.both(G1Frames.bytes(G1Op.HEAD_UP_ACTION, length, 0, 0, 0x03, if (c.enabled) 0 else NOTHING))
            .then { it.copy(headUpEnabled = c.enabled, headUpAngle = c.angle) }
    }

    private suspend fun silent(on: Boolean): PortResult {
        val r = transport.both(G1Frames.bytes(G1Op.SILENT, if (on) SILENT else NORMAL, if (on) 0 else 1))
        if (r != PortResult.Ok) return r
        val mode = ask(G1Frames.bytes(G1Op.GET_MODE)) ?: return PortResult.Rejected(null, "no answer from the glasses")
        silenced(mode[2] == SILENT)
        return if ((mode[2] == SILENT) == on) PortResult.Ok else PortResult.Rejected(mode[2], "the glasses kept their mode")
    }

    private suspend fun level(step: HeadLevelStep): PortResult {
        val r = right(
            when (step) {
                HeadLevelStep.Reset -> G1Frames.framed(G1Op.HEAD_ZERO, transport.seq(), 0x01)
                HeadLevelStep.Start -> levelFrame(1, 0)
                HeadLevelStep.Confirm -> levelFrame(1, 1)
                HeadLevelStep.Cancel -> levelFrame(0, 0)
            },
        )
        change { it.copy(levelling = step == HeadLevelStep.Start && r == PortResult.Ok) }
        if (step == HeadLevelStep.Confirm) right(levelFrame(0, 0))
        return r
    }

    private fun levelFrame(open: Int, keep: Int) = G1Frames.framed(G1Op.HEAD_ZERO, transport.seq(), 0x02, G1Frames.bytes(open, keep))
    private fun setting(sub: Int, value: ByteArray) = G1Frames.framed(G1Op.SETTING, transport.seq(), sub, value)

    /** The right arm passes these on to the left one. */
    private suspend fun right(frame: ByteArray) = transport.one(Lens.Right, frame)
    private suspend fun ask(frame: ByteArray): G1Inbound? = transport.ask(Lens.Right, frame)?.takeIf { it[1] != G1Op.ACK_FAIL }

    private inline fun PortResult.then(edit: (GlassesSettings) -> GlassesSettings): PortResult {
        if (this == PortResult.Ok) change(edit)
        return this
    }

    private inline fun change(edit: (GlassesSettings) -> GlassesSettings) = state.update { edit(it ?: GlassesSettings()) }

    private companion object {
        const val POSITION = 0x02
        const val DOUBLE_TAP = 0x05
        const val SILENT = 0x0C
        const val NORMAL = 0x0A
        const val NOTHING = 2

        /** The app's scale, and the glasses'. */
        const val FULL = 100
        const val BRIGHTEST = 42
        val ANGLES = 0..60
        val HEIGHTS = 0..8
        val DEPTHS = 1..9

        /** By their number. */
        val DOUBLE_TAPS = listOf(
            DoubleTapAction.None, DoubleTapAction.Navigate, DoubleTapAction.Translate, DoubleTapAction.Teleprompt, DoubleTapAction.Dashboard,
            DoubleTapAction.Transcribe,
        )

        /** By their number, from 1. */
        val LANGUAGES = listOf("zh", "en", "ja", "ko", "fr", "de", "es", "ru", "nl", "no", "da", "sv", "fi", "it", "pl", "cs", "pt", "tr")
    }
}
