package net.prototux.nothingeven.core.sim

import kotlinx.coroutines.Job
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.link.CharId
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
)

/**
 * The R1 ring's phone link (`RING.md`): one central at a time, Battery and Device Information services,
 * wake on motion. A sleeping ring neither advertises nor accepts connections (`RING.md` lists "asleep"
 * next to "another central owns it" as why nothing answers; how it sleeps is unverified on hardware).
 *
 * Not modelled (stub): the ring command protocol on `bae80012`/`bae80013` (CRC-32C batches, `RING.md`
 * "Framing"). Writes there are logged and never answered, as when the official app holds the ring.
 */
class RingSim(world: SimWorld, val config: RingSimConfig = RingSimConfig()) :
    SimPeripheral(world, config.addr) {
    override val name: String = config.name
    override val characteristics: Set<CharId> = RingGatt.ALL
    override val advertisedServices: Set<Uuid> = setOf(RingGatt.SERVICE)

    private var asleep = false
    private var battery = config.battery
    private var sleepTimer: Job? = null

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

    /** Battery level changes; subscribed centrals get a standard Battery Level notification. */
    suspend fun setBattery(level: Int) = env.locked {
        battery = level.coerceIn(0, 100)
        if (!asleep) connections.forEach { notifyAfter(it, RingGatt.BATTERY_LEVEL, listOf(byteArrayOf(battery.toByte())), Duration.ZERO) }
    }

    override fun reachable(): Boolean = !asleep && super.reachable()

    override fun onWrite(conn: SimConnection, ch: CharId, data: ByteArray) {
        env.record(SimRecord.Note(env.now(), addr, "ring command write of ${data.size} B on $ch not answered (not modelled)"))
    }

    override fun onRead(ch: CharId): ByteArray? = when (ch) {
        RingGatt.BATTERY_LEVEL -> byteArrayOf(battery.toByte())
        RingGatt.DIS_MODEL -> config.model.encodeToByteArray()
        RingGatt.DIS_SERIAL -> config.serial.encodeToByteArray()
        RingGatt.DIS_FIRMWARE -> config.firmware.encodeToByteArray()
        RingGatt.DIS_HARDWARE -> config.hardware.encodeToByteArray()
        else -> null
    }

    override fun onDisconnected(conn: SimConnection) = scheduleSleep()

    private fun scheduleSleep() {
        val idle = config.sleepAfterIdle ?: return
        sleepTimer?.cancel()
        sleepTimer = env.after(idle) {
            if (connections.isEmpty() && !asleep) {
                asleep = true
                env.record(SimRecord.Note(env.now(), addr, "asleep"))
            }
        }
    }
}

/** R1 GATT table (`RING.md` "Phone ↔ ring link"; v1 `protocol/Services.kt` for the standard UUIDs). */
object RingGatt {
    private fun vendor(suffix: String) = Uuid.parse("bae8$suffix-4f05-4503-8e65-3af1f7329d1f")
    private fun sig(short: String) = Uuid.parse("0000$short-0000-1000-8000-00805f9b34fb")

    val SERVICE: Uuid = vendor("0001")
    val WRITE = CharId(SERVICE, vendor("0012"))
    val NOTIFY = CharId(SERVICE, vendor("0013"))
    val STATUS = CharId(SERVICE, vendor("0010"))
    val PHONE_NOTIFY = CharId(SERVICE, vendor("0011"))

    val BATTERY_SERVICE: Uuid = sig("180f")
    val BATTERY_LEVEL = CharId(BATTERY_SERVICE, sig("2a19"))

    val DIS_SERVICE: Uuid = sig("180a")
    val DIS_MODEL = CharId(DIS_SERVICE, sig("2a24"))
    val DIS_SERIAL = CharId(DIS_SERVICE, sig("2a25"))
    val DIS_FIRMWARE = CharId(DIS_SERVICE, sig("2a26"))
    val DIS_HARDWARE = CharId(DIS_SERVICE, sig("2a27"))

    val ALL: Set<CharId> =
        setOf(WRITE, NOTIFY, STATUS, PHONE_NOTIFY, BATTERY_LEVEL, DIS_MODEL, DIS_SERIAL, DIS_FIRMWARE, DIS_HARDWARE)
}
