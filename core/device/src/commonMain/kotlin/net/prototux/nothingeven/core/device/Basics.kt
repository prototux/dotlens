package net.prototux.nothingeven.core.device

enum class Lens { Left, Right }

enum class Hand { Left, Right }

/** Where a gesture was made. Only some firmware events carry it (`G2_BLE_PROTOCOL.md` §6.6). */
enum class InputSource { LeftTouchpad, RightTouchpad, Ring }

enum class GlassesModel { G1, G2 }

/** Result of every port and surface call: status is returned, never thrown. */
sealed interface PortResult {
    data object Ok : PortResult
    data object NotConnected : PortResult
    /** This device or firmware lacks the operation. */
    data object Unsupported : PortResult
    data object Cancelled : PortResult
    /** The device answered with an error status, or a write failed. */
    data class Rejected(val code: Int?, val detail: String) : PortResult
}
