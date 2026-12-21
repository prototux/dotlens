package net.prototux.dotlens.platform.android.ble

import net.prototux.dotlens.core.link.BdAddr
import net.prototux.dotlens.core.link.CharId
import net.prototux.dotlens.core.link.ConnPriority
import net.prototux.dotlens.core.link.PhyPref
import net.prototux.dotlens.core.link.WriteMode
import net.prototux.dotlens.device.g2.protocol.G2Gatt

internal object G2Chars {
    val ADDR = BdAddr.of("02:00:00:B2:CD:52")
    val WRITE = G2Gatt.MAIN_WRITE
    val NOTIFY = G2Gatt.MAIN_NOTIFY
    val FILE_NOTIFY = G2Gatt.FILE_NOTIFY
}

/**
 * A scripted GATT client. Callbacks fire synchronously inside the start call unless a status is null,
 * in which case the test completes the operation by calling [callbacks] itself.
 */
internal class FakePort(private val chars: Set<CharId>, private val callbacks: GattCallbacks) : GattPort {
    val calls = mutableListOf<String>()
    val writes = mutableListOf<ByteArray>()
    var closed = false

    var discoverStatus: Int? = GattCodes.GATT_SUCCESS
    var cccdStatus: Int? = GattCodes.GATT_SUCCESS
    var writeStart = GattCodes.STARTED
    var writeStatus: Int? = GattCodes.GATT_SUCCESS
    var mtuStart = GattCodes.STARTED
    var mtuReply: Pair<Int, Int>? = 247 to GattCodes.GATT_SUCCESS
    var priorityAccepted = true

    /** Read answers by characteristic: value and status; a missing entry never calls back. */
    val reads = HashMap<CharId, Pair<ByteArray, Int>>()
    var readStart = GattCodes.STARTED

    override fun discoverServices(): Int {
        calls += "discover"
        discoverStatus?.let(callbacks::onServicesDiscovered)
        return GattCodes.STARTED
    }

    override fun has(ch: CharId) = ch in chars

    override fun enableNotify(ch: CharId): Int {
        calls += "notify $ch"
        cccdStatus?.let { callbacks.onDescriptorWrite(ch, it) }
        return GattCodes.STARTED
    }

    override fun write(ch: CharId, data: ByteArray, mode: WriteMode): Int {
        calls += "write ${data.size}"
        if (writeStart != GattCodes.STARTED) return writeStart
        writes += data
        writeStatus?.let { callbacks.onCharacteristicWrite(ch, it) }
        return GattCodes.STARTED
    }

    override fun read(ch: CharId): Int {
        calls += "read $ch"
        if (readStart != GattCodes.STARTED) return readStart
        reads[ch]?.let { (value, status) -> callbacks.onCharacteristicRead(ch, value, status) }
        return GattCodes.STARTED
    }

    override fun requestMtu(mtu: Int): Int {
        calls += "mtu $mtu"
        if (mtuStart != GattCodes.STARTED) return mtuStart
        mtuReply?.let { (value, status) -> callbacks.onMtuChanged(value, status) }
        return GattCodes.STARTED
    }

    override fun requestPriority(priority: ConnPriority): Boolean {
        calls += "priority $priority"
        return priorityAccepted
    }

    override fun preferPhy(phy: PhyPref): Boolean {
        calls += "phy $phy"
        return true
    }

    override fun disconnect() {
        calls += "disconnect"
    }

    override fun close() {
        closed = true
    }
}

internal sealed interface DialScript {
    /** Connects at once. */
    data object Connect : DialScript

    /** The attempt ends with a disconnect callback carrying [status]. */
    data class Drop(val status: Int) : DialScript

    /** No connection callback ever (device away, autoConnect waiting). */
    data object Silent : DialScript

    data class Unavailable(val detail: String) : DialScript
}

internal class FakeDialer(
    vararg script: DialScript,
    private val chars: Set<CharId> = setOf(G2Chars.WRITE, G2Chars.NOTIFY),
) : GattDialer {
    private val script = script.toMutableList()
    val ports = mutableListOf<FakePort>()
    val autoConnect = mutableListOf<Boolean>()
    val randomHints = mutableListOf<Boolean>()
    lateinit var callbacks: GattCallbacks

    /** Bluetooth switched off, say. */
    var off: String? = null

    override fun unavailable(): String? = off

    /** Applied to each new port before its connection callback fires. */
    var configure: (FakePort) -> Unit = {}

    val port: FakePort get() = ports.last()

    override fun dial(autoConnect: Boolean, callbacks: GattCallbacks, mayBeRandomStatic: Boolean): Dial {
        this.randomHints += mayBeRandomStatic
        this.autoConnect += autoConnect
        this.callbacks = callbacks
        // The last entry repeats.
        val step = if (script.size > 1) script.removeAt(0) else script.firstOrNull() ?: DialScript.Connect
        if (step is DialScript.Unavailable) return Dial.Unavailable(step.detail)
        val port = FakePort(chars, callbacks).also(configure)
        ports += port
        when (step) {
            DialScript.Connect -> callbacks.onConnectionState(GattCodes.GATT_SUCCESS, connected = true)
            is DialScript.Drop -> callbacks.onConnectionState(step.status, connected = false)
            DialScript.Silent, is DialScript.Unavailable -> Unit
        }
        return Dial.Started(port)
    }
}
