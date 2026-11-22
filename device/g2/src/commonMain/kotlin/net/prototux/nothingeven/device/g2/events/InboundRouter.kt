package net.prototux.nothingeven.device.g2.events

import g2.conversate.ConversateDataPackage
import g2.dashboard.DashboardDataPackage
import g2.dashboard.eDashboardCommandId
import g2.even_ai.EvenAIDataPackage
import g2.evenhub.EvenHub_Cmd_List
import g2.evenhub.evenhub_main_msg_ctx
import g2.g2_setting.G2SettingPackage
import g2.navigation.navigation_main_msg_ctx
import g2.note.NoteDataPackage
import g2.onboarding.OnboardingDataPackage
import g2.quicklist.QuicklistDataPackage
import g2.sync_info.Sync_Info_Cmd_list
import g2.sync_info.sync_info_main_msg_ctx
import g2.teleprompt.TelepromptDataPackage
import g2.terminal.TerminalDataPackage
import g2.transcribe.TranscribeDataPackage
import g2.translate.TranslateDataPackage
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import net.prototux.nothingeven.core.device.ForwardedInput
import net.prototux.nothingeven.core.device.GlassesEvent
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.UnknownFrame
import net.prototux.nothingeven.core.device.UnknownLog
import net.prototux.nothingeven.core.link.LinkMode
import net.prototux.nothingeven.device.g2.input.AiTriggers
import net.prototux.nothingeven.device.g2.input.ForwardedInputs
import net.prototux.nothingeven.device.g2.input.WearEvents
import net.prototux.nothingeven.device.g2.plugins.HubMenuEvents
import net.prototux.nothingeven.device.g2.ports.G2DashboardPort
import net.prototux.nothingeven.device.g2.ports.G2SettingsPort
import net.prototux.nothingeven.device.g2.ports.G2TextPort
import net.prototux.nothingeven.device.g2.protocol.DeviceInfoReply
import net.prototux.nothingeven.device.g2.protocol.Inbound
import net.prototux.nothingeven.device.g2.protocol.ServiceTable
import net.prototux.nothingeven.device.g2.surface.HubPageState
import net.prototux.nothingeven.device.g2.transport.G2Reply

/**
 * Turns decoded frames into driver state and [GlassesEvent]s. Frames no decoder claims go to the
 * [UnknownLog] and out as [GlassesEvent.Unknown]. Called from one coroutine, in arrival order.
 */
class InboundRouter(
    private val status: MutableStateFlow<GlassesStatus>,
    private val settings: G2SettingsPort,
    private val text: G2TextPort,
    private val dashboard: G2DashboardPort,
    private val unknownLog: UnknownLog,
    private val emit: suspend (GlassesEvent) -> Unit,
    private val setMode: (LinkMode) -> Unit,
    private val wallClock: Clock,
    private val monotonic: Clock,
    private val log: (String) -> Unit,
    /** Every Even AI frame, for the Even AI port: lens, whether it is a notify, the package. */
    private val evenAi: (Lens, Boolean, EvenAIDataPackage) -> Unit = { _, _, _ -> },
    /** Every Navigate frame, for the navigation port: lens, whether it is a notify, the message. */
    private val navigation: (Lens, Boolean, navigation_main_msg_ctx) -> Unit = { _, _, _ -> },
    /** Every Conversate frame, for the Conversate port: lens, whether it is a notify, the package. */
    private val conversate: (Lens, Boolean, ConversateDataPackage) -> Unit = { _, _, _ -> },
    /** Every Terminal frame, for the Terminal port: lens, whether it is a notify, the package. */
    private val terminal: (Lens, Boolean, TerminalDataPackage) -> Unit = { _, _, _ -> },
    /** Every QuickList frame, for the QuickList port. */
    private val quickList: (Lens, Boolean, QuicklistDataPackage) -> Unit = { _, _, _ -> },
    /** Every notes-app frame, for the note port. */
    private val note: (Lens, Boolean, NoteDataPackage) -> Unit = { _, _, _ -> },
    /** Every Translate, Transcribe and Teleprompt frame, for their ports: lens, whether it is a notify, the package. */
    private val translate: (Lens, Boolean, TranslateDataPackage) -> Unit = { _, _, _ -> },
    private val transcribe: (Lens, Boolean, TranscribeDataPackage) -> Unit = { _, _, _ -> },
    private val teleprompt: (Lens, Boolean, TelepromptDataPackage) -> Unit = { _, _, _ -> },
    /** Every binary frame besides file-service acks (G2: the OTA service on SID 192), for the OTA port. */
    private val binary: (Lens, Inbound.Binary) -> Unit = { _, _ -> },
    /** A surface page (plugins), told when the glasses end it like the text port's page. */
    private val surfacePage: HubPageState = HubPageState.NONE,
) {
    private var lastInput: Pair<ForwardedInput, Instant>? = null
    private val menuStarts = HubMenuEvents(DUPLICATE_WINDOW)

    suspend fun route(lens: Lens, inbound: Inbound) {
        when (inbound) {
            is Inbound.Unknown -> unknown(inbound)
            is Inbound.Rejected -> log("[$lens] ${ServiceTable.key(inbound.message.sid)} rejected, result ${inbound.message.resultCode}")
            // File-service acks are matched by the link host; the OTA port parses its own frames.
            is Inbound.Binary -> binary(lens, inbound)
            is Inbound.Decoded -> decoded(lens, inbound)
        }
    }

    private suspend fun decoded(lens: Lens, inbound: Inbound.Decoded) {
        when (val body = inbound.body) {
            is evenhub_main_msg_ctx -> hub(body)
            is G2SettingPackage -> {
                DeviceInfoReply.parse(inbound.message.payload)?.let { deviceInfo(lens, it) }
                body.deviceSendInfoToApp?.silentModeSwitch?.let { settings.onSilentModeReport(it != 0) }
            }
            is OnboardingDataPackage -> WearEvents.decode(body)?.let { on ->
                status.update { s -> s.copy(wearing = on) }
                emit(GlassesEvent.Wear(on))
            }
            is EvenAIDataPackage -> {
                AiTriggers.decode(body)?.let { emit(it) }
                evenAi(lens, inbound.message.isNotify, body)
            }
            // Logged, never acted on (I112): on hardware every 0d-01 seen had foregroundAppID absent, 3 or 4094, never
            // 224, around Hub launches, head-up, wear and dashboard toggles, and closing the page on it froze Pong
            // after its first frame. G2CC ignores 0d-01 and its Hub pages keep updating.
            is sync_info_main_msg_ctx -> if (body.cmdList == Sync_Info_Cmd_list.OS_NOTIFY_SYNC_INFO) {
                log("[$lens] sync_info ${SyncInfoPeek.describe(inbound.message.payload)}; page up: ${text.pageUp || surfacePage.pageUp}")
            }
            is DashboardDataPackage -> dashboardFrame(inbound, body)
            is navigation_main_msg_ctx -> navigation(lens, inbound.message.isNotify, body)
            is ConversateDataPackage -> conversate(lens, inbound.message.isNotify, body)
            is TerminalDataPackage -> terminal(lens, inbound.message.isNotify, body)
            is QuicklistDataPackage -> quickList(lens, inbound.message.isNotify, body)
            is NoteDataPackage -> note(lens, inbound.message.isNotify, body)
            is TranslateDataPackage -> translate(lens, inbound.message.isNotify, body)
            is TranscribeDataPackage -> transcribe(lens, inbound.message.isNotify, body)
            is TelepromptDataPackage -> teleprompt(lens, inbound.message.isNotify, body)
            else -> {}
        }
    }

    /** Glasses-side dashboard traffic (`PROTOCOL_NATIVE.md` §2.1-§2.3); replies to our pushes are matched by the host. */
    private suspend fun dashboardFrame(inbound: Inbound.Decoded, body: DashboardDataPackage) {
        when (body.commandId) {
            eDashboardCommandId.APP_Respond -> if (inbound.message.isNotify) {
                val reply = dashboard.answer(inbound.msgId ?: 0, body.appReceive?.packageId ?: 0)
                if (reply is G2Reply.Failed) log("dashboard answer failed: ${reply.result}")
                if (body.appReceive?.widgetComponents?.news?.applyEvent != null) dashboard.onNewsWanted()
            }
            // The reader scrolled past the last article: the only way the news widget is refilled (v1).
            eDashboardCommandId.DEV_REQUEST_NEWS_UPGRADE -> dashboard.onNewsWanted()
            eDashboardCommandId.DEV_RESPONSE_CLEAR_ALL_DATA -> dashboard.onClearAllDone()
            eDashboardCommandId.Dashboard_Respond -> if (inbound.message.isNotify) {
                body.dashboardRespond?.flag?.let { log("dashboard: unsolicited respond, flag $it") }
            }
            else -> {}
        }
    }

    private suspend fun hub(body: evenhub_main_msg_ctx) {
        if (HubMenuEvents.isMenuStart(body)) {
            menuStarts.opened(body, monotonic.now())?.let { emit(it) }
            return
        }
        if (body.Cmd != EvenHub_Cmd_List.OS_NOITY_EVENT_TO_APP_PACKET) return
        val input = body.DevEvent?.let(ForwardedInputs::decode) ?: return
        // The official lifecycle ends a page on SYSTEM_EXIT and on ABNORMAL_EXIT (everything-evenhub handle-input).
        when (input) {
            ForwardedInput.SystemExit -> pageEnded("SYSTEM_EXIT")
            ForwardedInput.Other(ForwardedInputs.ABNORMAL_EXIT) -> pageEnded("ABNORMAL_EXIT")
            else -> {}
        }
        // Both lenses can report one gesture; drop the copy (v1 G2Session.onPacket, 250 ms window).
        val now = monotonic.now()
        val last = lastInput
        if (last != null && last.first == input && now - last.second < DUPLICATE_WINDOW) return
        lastInput = input to now
        emit(input)
    }

    /** The glasses ended the Hub page: every page end is logged with its reason. */
    private fun pageEnded(reason: String) {
        val up = text.pageUp || surfacePage.pageUp
        log("evenhub: page closed by the glasses ($reason)${if (up) "" else ", no page was up"}")
        text.pageClosed()
        surfacePage.pageClosed()
        setMode(LinkMode.Native)
    }

    private fun deviceInfo(lens: Lens, info: DeviceInfoReply) {
        settings.onDeviceInfo(info)
        status.update { s ->
            val firmware = s.firmware.toMutableMap()
            info.firmwareLeft?.let { firmware[Lens.Left] = it }
            info.firmwareRight?.let { firmware[Lens.Right] = it }
            s.copy(
                // One battery value per reply; it is attributed to the lens that sent it.
                battery = info.battery?.let { s.battery + (lens to it) } ?: s.battery,
                charging = info.charging ?: s.charging,
                firmware = firmware,
            )
        }
    }

    private suspend fun unknown(inbound: Inbound.Unknown) {
        val m = inbound.message
        log("unknown frame ${ServiceTable.key(m.sid)} cmd=${inbound.command}: ${inbound.reason}")
        val firmware = status.value.firmware[Lens.Right]
        unknownLog.record(UnknownFrame(wallClock.now(), GlassesModel.G2, m.sid, inbound.command, firmware, m.payload))
        emit(GlassesEvent.Unknown(m.sid, inbound.command, m.payload))
    }

    companion object {
        val DUPLICATE_WINDOW = 250.milliseconds
    }
}
