package net.prototux.nothingeven.core.sim

import kotlinx.coroutines.Job
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.link.CharId
import net.prototux.nothingeven.core.sim.ring.RingCommandService
import net.prototux.nothingeven.device.g2.protocol.R1Gatt
import net.prototux.nothingeven.device.g2.ring.R1StandardGatt
import kotlin.time.Duration
import kotlin.uuid.Uuid

data class RingSimConfig(
    val addr: BdAddr = BdAddr.of("02:00:00:00:03:01"),
    /** Advert name: v1 `Scanner.kt` matches rings on "R1"; the exact official name is unverified. */
    val name: String = "Even R1_SIM001",
    val battery: Int = 80,
    /** `G2_BLE_PROTOCOL.md` §11: ring firmware "2.2.0.0014", sensor/HW "603MV1.9.3". */
    val firmware: String = "2.2.0.0014",
    val hardware: String = "603MV1.9.3",
    val model: String = "R1",
    val serial: String = "SIM001",
    /**
     * Idle time after which an unconnected ring sleeps until [RingSim.motion]. `RING.md` only says it "wakes
     * on motion/tap"; the idle delay is unknown, so null (never sleeps) is the default.
     */
    val sleepAfterIdle: Duration? = null,
    /**
     * Also sleep while connected once [sleepAfterIdle] passes without motion or command traffic, dropping the
     * link (supervision timeout). Whether the R1 does this is unverified; it models "the ring went quiet".
     */
    val sleepWhileConnected: Boolean = false,
)

/**
 * The R1 ring's phone link (`RING.md`): one central at a time, Battery and Device Information services,
 * wake on motion. A sleeping ring neither advertises nor accepts connections (`RING.md` lists "asleep"
 * next to "another central owns it" as why nothing answers; how it sleeps is unverified on hardware).
 *
 * The command protocol on `bae80012`/`bae80013` is [RingCommandService]: pairAuth, device status and info,
 * and the daily health records set with [setHealth].
 */
class RingSim(world: SimWorld, val config: RingSimConfig = RingSimConfig()) :
    SimPeripheral(world, config.addr) {
    override val name: String = config.name
    override val characteristics: Set<CharId> = RingGatt.ALL
    override val advertisedServices: Set<Uuid> = setOf(RingGatt.SERVICE)

    private var asleep = false
    private var battery = config.battery

    /** What Device Information reports; a DFU replaces it (`firmware.RingDfuSim`). */
    internal var firmware = config.firmware

    /**
     * In its DFU bootloader (`firmware.RingDfuSim`): an interrupted update leaves it there, where it neither
     * advertises nor accepts the app's connections until an update runs to the end.
     */
    internal var inBootloader = false
    private var sleepTimer: Job? = null
    private val commands = RingCommandService(this, config.firmware) { battery }

    init {
        world.register(this)
        scheduleSleep()
    }

    /** Sim-only: whether the ring is asleep now. */
    suspend fun isAsleep(): Boolean = env.locked { asleep }

    /** The wearer moves or taps the ring: it wakes and advertises again. */
    suspend fun motion() = env.locked {
        if (asleep) env.record(SimRecord.Note(env.now(), addr, "woke on motion"))
        asleep = false
        scheduleSleep()
    }

    /** Sets the daily record the ring answers for [metric] (`RING.md` 1-6), e.g. built with `RingSimHealth`. */
    suspend fun setHealth(metric: Int, payload: ByteArray) = env.locked { commands.setRecord(metric, payload) }

    /**
     * Another app on the phone (the official Even app) holds the ring's command session: the GATT link and the
     * standard services still work, commands go unanswered (`RING.md` "One central at a time").
     */
    suspend fun holdSession(held: Boolean) = env.locked { commands.heldElsewhere = held }

    /** Battery level changes; subscribed centrals get a standard Battery Level notification. */
    suspend fun setBattery(level: Int) = env.locked {
        battery = level.coerceIn(0, 100)
        if (!asleep) connections.forEach { notifyAfter(it, RingGatt.BATTERY_LEVEL, listOf(byteArrayOf(battery.toByte())), Duration.ZERO) }
    }

    override fun reachable(): Boolean = !asleep && !inBootloader && super.reachable()

    override fun onWrite(conn: SimConnection, ch: CharId, data: ByteArray) {
        if (ch != RingGatt.WRITE) {
            env.record(SimRecord.Note(env.now(), addr, "ring write of ${data.size} B on $ch not modelled"))
            return
        }
        if (config.sleepWhileConnected) scheduleSleep()
        commands.onWrite(conn, data)
    }

    override fun onRead(ch: CharId): ByteArray? = when (ch) {
        RingGatt.BATTERY_LEVEL -> byteArrayOf(battery.toByte())
        RingGatt.DIS_MODEL -> config.model.encodeToByteArray()
        RingGatt.DIS_SERIAL -> config.serial.encodeToByteArray()
        RingGatt.DIS_FIRMWARE -> firmware.encodeToByteArray()
        RingGatt.DIS_HARDWARE -> config.hardware.encodeToByteArray()
        else -> null
    }

    override fun onConnected(conn: SimConnection) {
        if (config.sleepWhileConnected) scheduleSleep()
    }

    override fun onDisconnected(conn: SimConnection) {
        commands.forget(conn)
        scheduleSleep()
    }

    private fun scheduleSleep() {
        val idle = config.sleepAfterIdle ?: return
        sleepTimer?.cancel()
        sleepTimer = env.after(idle) {
            if (asleep || (connections.isNotEmpty() && !config.sleepWhileConnected)) return@after
            asleep = true
            env.record(SimRecord.Note(env.now(), addr, "asleep"))
            dropAll(SimTimings.HCI_CONNECTION_TIMEOUT, "ring asleep")
        }
    }
}

/**
 * R1 GATT table (`RING.md` "Phone ↔ ring link"). The command channel and standard services come from
 * :device:g2 (I13); the status and phone-notify characteristics are listed only so the sim exposes them.
 */
object RingGatt {
    private fun vendor(suffix: String) = Uuid.parse("bae8$suffix-4f05-4503-8e65-3af1f7329d1f")

    val SERVICE: Uuid = vendor("0001")
    val WRITE = R1Gatt.COMMAND_WRITE
    val NOTIFY = R1Gatt.COMMAND_NOTIFY
    val STATUS = CharId(SERVICE, vendor("0010"))
    val PHONE_NOTIFY = CharId(SERVICE, vendor("0011"))

    val BATTERY_LEVEL = R1StandardGatt.BATTERY_LEVEL
    val DIS_MODEL = R1StandardGatt.DIS_MODEL
    val DIS_SERIAL = R1StandardGatt.DIS_SERIAL
    val DIS_FIRMWARE = R1StandardGatt.DIS_FIRMWARE
    val DIS_HARDWARE = R1StandardGatt.DIS_HARDWARE

    val ALL: Set<CharId> =
        setOf(WRITE, NOTIFY, STATUS, PHONE_NOTIFY, BATTERY_LEVEL, DIS_MODEL, DIS_SERIAL, DIS_FIRMWARE, DIS_HARDWARE)
}
