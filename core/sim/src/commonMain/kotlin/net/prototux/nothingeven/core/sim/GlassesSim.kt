package net.prototux.nothingeven.core.sim

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.prototux.nothingeven.core.device.ForwardedInput
import net.prototux.nothingeven.core.device.InputSource
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.sim.conversate.ConversateService
import net.prototux.nothingeven.core.sim.conversate.ConversateSim
import net.prototux.nothingeven.core.sim.evenai.EvenAiService
import net.prototux.nothingeven.core.sim.evenai.EvenAiSim
import net.prototux.nothingeven.core.sim.firmware.OtaService
import net.prototux.nothingeven.core.sim.firmware.OtaSim
import net.prototux.nothingeven.core.sim.navigate.NavigateSim
import net.prototux.nothingeven.core.sim.navigate.NavigationService
import net.prototux.nothingeven.core.sim.notes.NoteService
import net.prototux.nothingeven.core.sim.notes.NoteSim
import net.prototux.nothingeven.core.sim.quicklist.QuickListService
import net.prototux.nothingeven.core.sim.quicklist.QuickListSim
import net.prototux.nothingeven.core.sim.surface.HubMenuStart
import net.prototux.nothingeven.core.sim.teleprompt.TeleprompterService
import net.prototux.nothingeven.core.sim.teleprompt.TeleprompterSim
import net.prototux.nothingeven.core.sim.transcribe.TranscribeService
import net.prototux.nothingeven.core.sim.transcribe.TranscribeSim
import net.prototux.nothingeven.core.sim.translate.TranslateService
import net.prototux.nothingeven.core.sim.translate.TranslateSim
import net.prototux.nothingeven.core.sim.terminal.TerminalService
import net.prototux.nothingeven.core.sim.terminal.TerminalSim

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
    /** News FIFO slots offered (`PROTOCOL_NATIVE.md` §2.2 step 2: "usually 5"). */
    val newsSlots: Int = 5,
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

    /** The native Even AI popup (SID 7). */
    val evenAi = EvenAiSim(world.env, firmware.evenAi)

    /** The native Navigate (SID 8). */
    val navigate = NavigateSim(world.env, firmware.navigation)

    /** The native Conversate screen (SID 0x0B). */
    val conversate = ConversateSim(world.env, firmware.conversate)

    /** The QuickList (SID 12) and the 2.4.1 notes app (SID 18). */
    val quickList = QuickListSim(world.env, firmware.quickList)
    val notes = NoteSim(world.env, firmware.notes)

    /** The native Translate (SID 5), Transcribe (SID 10) and Teleprompt (SID 6) apps. */
    val translate = TranslateSim(world.env, firmware.translate)
    val transcribe = TranscribeSim(world.env, firmware.transcribe)
    val teleprompter = TeleprompterSim(world.env, firmware.teleprompter)

    /** The Terminal app (SID 48). */
    val terminal = TerminalSim(world.env, firmware.terminal)

    /** The OTA service (SIDs 192/193), in the placeholder layout of `OtaWire`. */
    val ota = OtaSim(world.env, firmware.ota)

    init {
        world.register(left)
        world.register(right)
        firmware.evenAi.push = { right.push(G2Svc.notify(EvenAiService.SID), it) }
        firmware.navigation.push = { right.push(G2Svc.notify(NavigationService.SID), it) }
        firmware.conversate.push = { right.push(G2Svc.notify(ConversateService.SID), it) }
        firmware.quickList.push = { right.push(G2Svc.notify(QuickListService.SID), it) }
        firmware.notes.push = { right.push(G2Svc.notify(NoteService.SID), it) }
        firmware.translate.push = { right.push(G2Svc.notify(TranslateService.SID), it) }
        firmware.transcribe.push = { right.push(G2Svc.notify(TranscribeService.SID), it) }
        firmware.teleprompter.push = { right.push(G2Svc.notify(TeleprompterService.SID), it) }
        firmware.terminal.push = { right.push(G2Svc.notify(TerminalService.SID), it) }
        firmware.mic.attach(left, right)
        firmware.relay = { target, replies -> lens(target).sendAll(replies) }
        firmware.ota.push = { right.push(G2Svc.notify(OtaService.CMD_SID), it) }
        firmware.ota.reboot = { downtime -> restart(downtime) }
    }

    fun lens(lens: Lens): G2LensSim = if (lens == Lens.Left) left else right

    /** Both lenses restart (after an OTA): links drop as on a supervision timeout and neither answers for [downtime]. */
    private fun restart(downtime: kotlin.time.Duration) {
        for (lens in listOf(left, right)) {
            lens.faults.blockedUntil = world.env.now() + downtime
            lens.dropAll(SimTimings.HCI_CONNECTION_TIMEOUT, "restarting after an update")
        }
    }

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
     * The wearer opens a phone-owned launcher entry (a plugin, `PROTOCOL_NATIVE.md` §3.3): both lenses send the menu
     * start, as observed in [M]. False when the launcher has no entry with [token] or the right lens is not connected.
     */
    suspend fun openHubApp(token: Int): Boolean = world.env.locked {
        if (firmware.view.value.menu.entries.none { it.appId == token }) return@locked false
        val frame = HubMenuStart.frame(token, firmware.nextDeviceMagic())
        left.push(G2Svc.notify(G2Svc.EVENHUB), frame)
        right.push(G2Svc.notify(G2Svc.EVENHUB), frame)
    }

    /**
     * Battery changes; pushed as an unsolicited `09-01` (§10, "roughly every 30-100 s") in the `09-00` layout
     * (cmd 2, f4). In 2.4.1 f5 is `DeviceSendInfoToAPP`, which has no battery field. Unverified on hardware.
     */
    suspend fun setBattery(level: Int): Boolean = world.env.locked {
        firmware.battery = level
        val body = PbWriter().varint(12, level)
        val frame = PbWriter().varint(1, DEVICE_INFO).varint(2, firmware.nextDeviceMagic()).msg(4, body)
        right.push(G2Svc.notify(G2Svc.SETTINGS), frame.toByteArray())
    }

    /**
     * The wearer picks the launcher's silent-mode entry (266): the firmware toggles silent mode and reports it as
     * `09-01 {f1=3, f5={f2=on}}` (`DeviceSendInfoToAPP.silentModeSwitch`, explicit even when 0: a oneof member).
     * False when the menu has no working silent-mode entry or nobody is connected to the right lens. That the
     * glasses report the toggle this way is unverified on hardware.
     */
    suspend fun selectSilentMode(): Boolean = world.env.locked {
        val v = firmware.view.value
        val entry = v.menu.entries.firstOrNull { it.appId == MenuService.SILENT_MODE_ID }
        if (entry == null || entry.label == MenuService.BROKEN) return@locked false
        val on = v.settings.silentMode != true
        firmware.update { it.copy(settings = it.settings.copy(silentMode = on)) }
        val report = PbWriter().varint(SILENT_MODE_SWITCH, if (on) 1 else 0)
        val frame = PbWriter().varint(1, DEVICE_SEND_TO_APP).varint(2, firmware.nextDeviceMagic()).msg(5, report)
        right.push(G2Svc.notify(G2Svc.SETTINGS), frame.toByteArray())
    }

    /**
     * The wearer puts the glasses on or takes them off: `10-01` onboarding EVENT `{f1=3, f5={f1=1 GLS_WEAR_STATUS,
     * f2=worn}}` (`onboarding.proto`). That the firmware reports wear outside onboarding is unverified on hardware.
     */
    suspend fun setWorn(worn: Boolean): Boolean = world.env.locked {
        firmware.update { it.copy(worn = worn) }
        val event = PbWriter().varint(1, GLS_WEAR_STATUS).apply { if (worn) varint(2, 1) }
        val frame = PbWriter().varint(1, ONBOARDING_EVENT).varint(2, firmware.nextDeviceMagic()).msg(5, event)
        // Wear changes are announced on 0d-01 too (g2-kit events.md "State change - sid=0x0d").
        right.push(G2Svc.notify(G2Svc.ONBOARDING), frame.toByteArray()) &&
            right.push(G2Svc.notify(G2Svc.SYNC_INFO), SyncInfo.WEAR)
    }

    /**
     * The wearer tilts the head up: the firmware announces it on 0d-01 (g2-kit events.md "State change"), in the
     * captured `{bg 1, fg 3}` shape. A Hub page stays up (G2CC's pages keep updating through head-up). False when
     * nobody is connected to the right lens.
     */
    suspend fun headUp(): Boolean = world.env.locked { right.push(G2Svc.notify(G2Svc.SYNC_INFO), SyncInfo.HEAD_UP) }

    /**
     * The reader scrolled past the last news article: DEV_REQUEST_NEWS_UPGRADE `01-01 {f1=11, f13={f1=1}}`
     * (`PROTOCOL_NATIVE.md` §2.2 step 5). The value of its `cmd` is unknown; 1 is a guess.
     */
    suspend fun requestMoreNews(): Boolean = world.env.locked {
        val frame = PbWriter().varint(1, NEWS_UPGRADE).varint(2, firmware.nextDeviceMagic()).msg(13, PbWriter().varint(1, 1))
        right.push(G2Svc.notify(G2Svc.DASHBOARD), frame.toByteArray())
    }

    /** How many news slots the FIFO offers from now on; a clear-all restores [GlassesSimConfig.newsSlots]. */
    suspend fun setNewsSlots(slots: Int) = world.env.locked { firmware.newsSlots = slots }

    private companion object {
        const val DEVICE_INFO = 2
        const val DEVICE_SEND_TO_APP = 3
        const val SILENT_MODE_SWITCH = 2
        const val ONBOARDING_EVENT = 3
        const val GLS_WEAR_STATUS = 1
        const val NEWS_UPGRADE = 11
    }
}
