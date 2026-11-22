package net.prototux.nothingeven.core.sim

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.prototux.nothingeven.core.device.ForwardedInput
import net.prototux.nothingeven.core.device.InputSource
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.link.BdAddr

/**
 * Addresses are locally administered fakes (no real MACs in the repo). Firmware strings follow the
 * per-lens pattern of `G2_BLE_PROTOCOL.md` §10; names follow `ble-uuids.md` (`Even G2_XX_L_YYYYYY`).
 */
data class GlassesSimConfig(
    val leftAddr: BdAddr = BdAddr.of("02:00:00:00:02:01"),
    val rightAddr: BdAddr = BdAddr.of("02:00:00:00:02:02"),
    val serial: String = "SIM001",
    val firmwareLeft: String = "2.2.2.202",
    val firmwareRight: String = "2.2.2.208",
    val battery: Int = 90,
    /** Requests other than `80` auth/sync before `80 type 4` on that lens are ignored. Unverified on hardware. */
    val requireAuth: Boolean = true,
    val timings: SimTimings = SimTimings(),
)

/**
 * A pair of G2 lenses. Connect to [right] and [left] through [SimWorld.central]; assert on [view] for
 * what the glasses show and on [SimEnv.log] for what they received, answered and dropped.
 */
class GlassesSim(private val world: SimWorld, val config: GlassesSimConfig = GlassesSimConfig()) {
    internal val firmware = G2Firmware(world.env, config)

    val left = G2LensSim(world, config.leftAddr, Lens.Left, "Even G2_32_L_${config.serial}", firmware)
    val right = G2LensSim(world, config.rightAddr, Lens.Right, "Even G2_32_R_${config.serial}", firmware)

    val view: StateFlow<GlassesView> = firmware.view.asStateFlow()

    init {
        world.register(left)
        world.register(right)
    }

    fun lens(lens: Lens): G2LensSim = if (lens == Lens.Left) left else right

    /**
     * The wearer touches a temple or the ring while a Hub page is up: an `e0-01` event from the right lens
     * (§1.1, §6.6). Returns false when it was not delivered (no page, or nobody connected to the right lens).
     */
    suspend fun input(event: ForwardedInput, source: InputSource? = null): Boolean = world.env.locked {
        val page = firmware.view.value.hub
        if (page == null) {
            firmware.drop(right.addr, G2Svc.notify(G2Svc.EVENHUB), DropReason.NoHubPage)
            return@locked false
        }
        right.push(G2Svc.notify(G2Svc.EVENHUB), InputEncoder.encode(event, source, firmware.nextDeviceMagic(), page))
    }

    /**
     * Battery changes; pushed as an unsolicited `09-01` (§10, "roughly every 30-100 s"). The body is the
     * `09-00` layout under `DeviceSendToAPP` (cmd 3, f5), which is unverified on hardware.
     */
    suspend fun setBattery(level: Int): Boolean = world.env.locked {
        firmware.battery = level
        val body = PbWriter().varint(12, level)
        val frame = PbWriter().varint(1, DEVICE_SEND_TO_APP).varint(2, firmware.nextDeviceMagic()).msg(5, body)
        right.push(G2Svc.notify(G2Svc.SETTINGS), frame.toByteArray())
    }

    private companion object {
        const val DEVICE_SEND_TO_APP = 3
    }
}
