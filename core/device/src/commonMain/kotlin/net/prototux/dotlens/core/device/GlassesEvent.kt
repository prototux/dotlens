package net.prototux.nothingeven.core.device

sealed interface GlassesEvent {
    data class Wear(val on: Boolean) : GlassesEvent

    /** The wearer picked a phone-owned menu entry ([net.prototux.nothingeven.core.device.plugins.HubMenuEntry]). */
    data class HubAppOpened(val token: Int) : GlassesEvent

    /** A frame no decoder claimed; the driver also writes it to the [UnknownLog]. */
    class Unknown(val channel: Int, val command: Int?, val raw: ByteArray) : GlassesEvent {
        override fun equals(other: Any?): Boolean =
            other is Unknown && other.channel == channel && other.command == command && other.raw.contentEquals(raw)

        override fun hashCode(): Int = (31 * channel + (command ?: -1)) * 31 + raw.contentHashCode()
        override fun toString(): String = "Unknown(channel=$channel, command=$command, ${raw.size} B)"
    }
}

enum class GestureKind { Click, ScrollTop, ScrollBottom, DoubleClick }

/**
 * What the firmware forwards to the phone (G2: `e0-01` OsEventType, `G2_BLE_PROTOCOL.md` §6.6).
 * List and text events carry no source; shortcuts the firmware runs itself never arrive here.
 */
sealed interface ForwardedInput : GlassesEvent {
    data object Click : ForwardedInput
    data object ScrollTop : ForwardedInput
    data object ScrollBottom : ForwardedInput
    data object DoubleClick : ForwardedInput
    data object FgEnter : ForwardedInput
    data object FgExit : ForwardedInput
    data object SystemExit : ForwardedInput
    data class ListSelect(val container: Int, val index: Int) : ForwardedInput
    data class TextEvent(val container: Int, val gesture: GestureKind) : ForwardedInput
    /** An event code with no mapping yet (G2: 6 ABNORMAL_EXIT and 8 IMU exist but were never seen). */
    data class Other(val code: Int) : ForwardedInput
}

/**
 * The user asked for the assistant. Kinds follow 2.4.1 `EvenAiInputMode` (wakeUp, longPress, menu, suggestion)
 * plus the short/long release of `LongPressInfo`; the wire mapping is unverified on hardware.
 */
data class AiTrigger(val kind: Kind, val source: InputSource? = null) : GlassesEvent {
    enum class Kind { WakeUp, LongPress, ShortLongPress, LongLongPress, Menu, Suggestion }
}
