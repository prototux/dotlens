package net.prototux.nothingeven.core.link

import kotlin.uuid.Uuid

/** A GATT characteristic, resolved by UUID at connect time (ATT handles drift between firmwares). */
data class CharId(val service: Uuid, val characteristic: Uuid)

enum class WriteMode { WithResponse, WithoutResponse }

/** Requested connection priority. BlueZ has no such knob; its adapter reports [TuneStatus.Unsupported]. */
enum class ConnPriority { Balanced, High, LowPower }

/** Preferred PHY: a hint only. The actual PHY arrives as [GattEvent.PhyChanged] and nothing may depend on 2M. */
enum class PhyPref { Le1M, Le2M }

enum class Phy { Le1M, Le2M, LeCoded }

enum class TuneStatus { Applied, Unsupported, Failed }

/** Outcome of one ATT write. A failed write never means the link is gone; only [GattEvent.Disconnected] does. */
sealed interface WriteStatus {
    data object Ok : WriteStatus
    data object NotConnected : WriteStatus
    data class UnknownCharacteristic(val ch: CharId) : WriteStatus
    data class TooLong(val size: Int, val max: Int) : WriteStatus
    /** [code] is the Android GATT status; BlueZ reports errors by name, so it is null there and [detail] has it. */
    data class Failed(val code: Int?, val detail: String) : WriteStatus
}

/** Outcome of one ATT read; failures reuse [WriteStatus] (not connected, unknown characteristic, GATT error). */
sealed interface ReadResult {
    class Value(val bytes: ByteArray) : ReadResult {
        override fun equals(other: Any?): Boolean = other is Value && other.bytes.contentEquals(bytes)
        override fun hashCode(): Int = bytes.contentHashCode()
        override fun toString(): String = "Value(${bytes.size} B)"
    }

    data class Failed(val status: WriteStatus) : ReadResult
}

/** Why a link dropped. [code] is the HCI/GATT reason when the platform reports one. */
data class DisconnectReason(val code: Int?, val byLocal: Boolean, val detail: String = "")

sealed interface GattEvent {
    data object Connected : GattEvent
    data class Disconnected(val reason: DisconnectReason) : GattEvent
    data class MtuChanged(val mtu: Int) : GattEvent
    data class PhyChanged(val tx: Phy, val rx: Phy) : GattEvent

    class Notify(val ch: CharId, val bytes: ByteArray) : GattEvent {
        override fun equals(other: Any?): Boolean =
            other is Notify && other.ch == ch && other.bytes.contentEquals(bytes)

        override fun hashCode(): Int = 31 * ch.hashCode() + bytes.contentHashCode()
        override fun toString(): String = "Notify($ch, ${bytes.size} B)"
    }
}
