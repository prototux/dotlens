package net.prototux.nothingeven.core.sim

import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.sim.audio.SimMic
import net.prototux.nothingeven.core.sim.evenai.EvenAiService
import net.prototux.nothingeven.core.sim.firmware.OtaService
import net.prototux.nothingeven.core.sim.navigate.NavigationService
import net.prototux.nothingeven.core.sim.conversate.ConversateService
import net.prototux.nothingeven.core.sim.notes.NoteService
import net.prototux.nothingeven.core.sim.quicklist.QuickListService
import net.prototux.nothingeven.core.sim.teleprompt.TeleprompterService
import net.prototux.nothingeven.core.sim.transcribe.TranscribeService
import net.prototux.nothingeven.core.sim.translate.TranslateService
import net.prototux.nothingeven.core.sim.terminal.TerminalService
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.link.CharId
import kotlin.time.Duration

/** A request frame after AA reassembly, with its top-level protobuf fields. */
internal class Request(val lens: Lens, val peer: BdAddr, val service: Int, val fields: List<PbField>) {
    val sid: Int get() = G2Svc.sid(service)
    val command: Int? = fields.int(1)
    val msgId: Long? = fields.varint(2)
}

/**
 * A frame the glasses send back [after] the request arrived, on [lens] (null: the lens the request came in on).
 * Hardware test 1 (fw 2.4.0.24) saw left-lens requests answered on the right link.
 */
internal class Reply(
    val service: Int,
    val payload: ByteArray,
    val after: Duration,
    val ch: CharId = G2Gatt.NOTIFY,
    val lens: Lens? = null,
) {
    fun on(lens: Lens): Reply = Reply(service, payload, after, ch, lens)
}

/**
 * The firmware model shared by both lenses: request rules, per-service handlers and the [view] state.
 * Field numbers come from the docs and `proto/g2`, decoded here by hand on purpose: the sim is an
 * independent model, so a schema mistake in the driver shows up as a sim failure instead of agreeing with it.
 */
internal class G2Firmware(private val env: SimEnv, val config: GlassesSimConfig) {
    val view = MutableStateFlow(GlassesView())
    val timings: SimTimings get() = config.timings
    var keepaliveWedged = false
    var battery = config.battery

    /** Per-lens firmware strings the device info reports; an OTA replaces them. */
    var firmwareLeft = config.firmwareLeft
    var firmwareRight = config.firmwareRight

    /** What the news FIFO offers on the next slot request (`PROTOCOL_NATIVE.md` §2.2 step 2). */
    var newsSlots = config.newsSlots

    /** Delivers replies meant for the other lens's link ([Reply.lens]); set by [GlassesSim]. */
    var relay: (Lens, List<Reply>) -> Unit = { _, _ -> }

    private var deviceMagic = 0
    private var hubWatchdog: Job? = null
    private val prelude = PreludeService(this)
    private val settings = SettingsService(this)
    private val hub = HubService(this)
    private val dashboard = DashboardService(this)
    private val notification = NotificationService(this)
    private val menu = MenuService(this)
    val evenAi = EvenAiService(this, env)
    val navigation = NavigationService(this)
    val conversate = ConversateService(this, env)
    val translate = TranslateService(this, env)
    val transcribe = TranscribeService(this)
    val teleprompter = TeleprompterService(this, env)
    val terminal = TerminalService(this)
    val quickList = QuickListService(this)
    val notes = NoteService(this)
    val mic = SimMic(env, view, timings.nativeAck)
    val ota = OtaService(this, env)

    fun handle(lens: Lens, peer: BdAddr, msg: AaMessage): List<Reply> {
        // SIDs 192/193 are binary, not protobuf (manifest); the OTA model applies the lens and auth rules itself.
        if (OtaService.claims(msg.service)) return ota.handle(lens, peer, msg)
        val fields = PbReader.read(msg.payload) ?: return drop(peer, msg.service, DropReason.Malformed)
        val req = Request(lens, peer, msg.service, fields)
        env.record(SimRecord.Received(env.now(), peer, msg.service, req.command, req.msgId?.toInt(), msg.payload.size))
        val id = req.msgId
        if (id != null && id > MAX_MSG_ID) {
            // G2_BLE_PROTOCOL.md §3 (hardware-verified): rejected silently, the app slot is dropped, link stays up.
            dropSlot("msgId $id > $MAX_MSG_ID")
            return drop(peer, msg.service, DropReason.MsgIdOverflow)
        }
        if (lens == Lens.Left && req.sid != G2Svc.DEV_SETTINGS) return drop(peer, msg.service, DropReason.LeftLensIgnores)
        if (config.requireAuth && req.sid != G2Svc.DEV_SETTINGS && lens !in view.value.authenticated) {
            return drop(peer, msg.service, DropReason.NotAuthenticated)
        }
        return when (req.sid) {
            G2Svc.DEV_SETTINGS -> prelude.devSettings(req)
            // SID 0x30 is the Terminal app; only the prelude's bare OPEN goes to the prelude model.
            G2Svc.INIT_30 -> if (terminal.claims(req)) terminal.handle(req) else prelude.handle(req)
            G2Svc.DISPLAY_TRIGGER, G2Svc.COMMIT, G2Svc.RING_RELAY -> prelude.handle(req)
            G2Svc.SETTINGS -> settings.handle(req)
            G2Svc.EVENHUB -> hub.handle(req).also { armHubWatchdog() }
            G2Svc.DASHBOARD -> dashboard.handle(req)
            G2Svc.NOTIFICATION -> notification.handle(req)
            G2Svc.MENU -> menu.handle(req)
            EvenAiService.SID -> evenAi.handle(req)
            NavigationService.SID -> navigation.handle(req)
            ConversateService.SID -> conversate.handle(req)
            QuickListService.SID -> quickList.handle(req)
            NoteService.SID -> notes.handle(req)
            TranslateService.SID -> translate.handle(req)
            TranscribeService.SID -> transcribe.handle(req)
            TeleprompterService.SID -> teleprompter.handle(req)
            else -> unmodelled(req)
        }
    }

    /** `c4`/`c5` file push on the file characteristic (§8); not protobuf. */
    fun handleFile(lens: Lens, peer: BdAddr, msg: AaMessage): List<Reply> {
        env.record(SimRecord.Received(env.now(), peer, msg.service, null, null, msg.payload.size))
        if (lens == Lens.Left) return drop(peer, msg.service, DropReason.LeftLensIgnores)
        return notification.file(msg, peer)
    }

    /** The generic reply: `{f1 = [type], f2 = msgId}` on `<sid>-00`. Echoing f1 is unverified for native services. */
    fun ack(req: Request, after: Duration = timings.nativeAck, type: Int? = req.command): Reply {
        val body = PbWriter()
        type?.let { body.varint(1, it) }
        req.msgId?.let { body.varint(2, it) }
        return Reply(G2Svc.reply(req.sid), body.toByteArray(), after)
    }

    fun unmodelled(req: Request): List<Reply> {
        env.record(SimRecord.Unmodelled(env.now(), req.peer, req.service, req.command))
        return listOf(ack(req))
    }

    fun drop(peer: BdAddr, service: Int?, reason: DropReason): List<Reply> {
        env.record(SimRecord.Dropped(env.now(), peer, service, reason))
        return emptyList()
    }

    fun note(peer: BdAddr?, text: String) = env.record(SimRecord.Note(env.now(), peer, text))

    fun update(change: (GlassesView) -> GlassesView) = view.update(change)

    /** The glasses' own counter for unsolicited frames, single byte like the phone's (§3). */
    fun nextDeviceMagic(): Int = deviceMagic.also { deviceMagic = (deviceMagic + 1) and MAX_MSG_ID.toInt() }

    /** An app slot ends without telling the phone. */
    fun dropSlot(why: String) {
        if (view.value.hub == null) return
        update { it.copy(hub = null, slotDrops = it.slotDrops + 1) }
        note(null, "app slot dropped: $why")
    }

    /**
     * A lens link ended. The lens forgets its session; the right lens also loses the Hub page, which is why
     * revive re-lays it out (PLAN §2.2 fix 15). Both inferred, unverified on hardware. Settings and dashboard
     * data persist (`PROTOCOL_NATIVE.md` §2.4: littlefs-backed).
     */
    fun linkLost(lens: Lens) {
        update { v -> v.copy(authenticated = v.authenticated - lens, hub = if (lens == Lens.Right) null else v.hub) }
        if (lens == Lens.Right) {
            hubWatchdog?.cancel()
            evenAi.linkLost()
            navigation.linkLost()
            conversate.linkLost()
            notes.linkLost()
            translate.linkLost()
            transcribe.linkLost()
            teleprompter.linkLost()
            terminal.linkLost()
            ota.linkLost()
        }
    }

    /** No `e0-20` traffic for [SimTimings.hubSessionTimeout] ends the page (see there for the source). */
    private fun armHubWatchdog() {
        val timeout = timings.hubSessionTimeout ?: return
        hubWatchdog?.cancel()
        if (view.value.hub != null) hubWatchdog = env.after(timeout) { dropSlot("no EvenHub traffic for $timeout") }
    }

    companion object {
        const val MAX_MSG_ID = 255L
    }
}
