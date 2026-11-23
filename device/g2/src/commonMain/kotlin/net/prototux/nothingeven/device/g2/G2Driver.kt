package net.prototux.nothingeven.device.g2

import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.prototux.nothingeven.core.device.FrameTrace
import net.prototux.nothingeven.core.device.Capabilities
import net.prototux.nothingeven.core.device.DashboardPort
import net.prototux.nothingeven.core.device.EvenAiPort
import net.prototux.nothingeven.core.device.GlassesDriver
import net.prototux.nothingeven.core.device.GlassesEvent
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.MenuPort
import net.prototux.nothingeven.core.device.NotificationPort
import net.prototux.nothingeven.core.device.OpenResult
import net.prototux.nothingeven.core.device.PairingStore
import net.prototux.nothingeven.core.device.Port
import net.prototux.nothingeven.core.device.PortKey
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.SettingsPort
import net.prototux.nothingeven.core.device.SurfaceSpec
import net.prototux.nothingeven.core.device.TeleprompterPort
import net.prototux.nothingeven.core.device.TextPort
import net.prototux.nothingeven.core.device.TranscribePort
import net.prototux.nothingeven.core.device.TranslatePort
import net.prototux.nothingeven.core.device.UnknownLog
import net.prototux.nothingeven.core.device.firmware.OtaPort
import net.prototux.nothingeven.core.device.firmware.flashTargetOf
import net.prototux.nothingeven.core.device.audio.Lc3DecoderFactory
import net.prototux.nothingeven.core.device.audio.MicPort
import net.prototux.nothingeven.core.device.conversate.ConversatePort
import net.prototux.nothingeven.core.device.navigate.NavigationPort
import net.prototux.nothingeven.core.device.notes.NotePort
import net.prototux.nothingeven.core.device.quicklist.QuickListPort
import net.prototux.nothingeven.core.device.terminal.TerminalPort
import net.prototux.nothingeven.core.link.BdAddr
import net.prototux.nothingeven.core.link.BleCentral
import net.prototux.nothingeven.core.link.LinkEngine
import net.prototux.nothingeven.core.link.LinkMetric
import net.prototux.nothingeven.core.link.LinkMode
import net.prototux.nothingeven.core.link.MonotonicClock
import net.prototux.nothingeven.device.g2.audio.G2Mic
import net.prototux.nothingeven.device.g2.conversate.G2ConversatePort
import net.prototux.nothingeven.device.g2.evenai.G2EvenAiPort
import net.prototux.nothingeven.device.g2.events.InboundRouter
import net.prototux.nothingeven.device.g2.firmware.G2OtaPort
import net.prototux.nothingeven.device.g2.link.G2LinkConfig
import net.prototux.nothingeven.device.g2.link.G2Steps
import net.prototux.nothingeven.device.g2.link.InitSequence
import net.prototux.nothingeven.device.g2.link.StepAction
import net.prototux.nothingeven.device.g2.link.StepOutcome
import net.prototux.nothingeven.device.g2.link.StepRunner
import net.prototux.nothingeven.device.g2.navigate.G2NavigationPort
import net.prototux.nothingeven.device.g2.notes.G2NotePort
import net.prototux.nothingeven.device.g2.ports.G2DashboardPort
import net.prototux.nothingeven.device.g2.ports.G2MenuPort
import net.prototux.nothingeven.device.g2.ports.G2NotificationPort
import net.prototux.nothingeven.device.g2.ports.G2SettingsPort
import net.prototux.nothingeven.device.g2.ports.G2TextPort
import net.prototux.nothingeven.device.g2.quicklist.G2QuickListPort
import net.prototux.nothingeven.device.g2.surface.EvenHubPages
import net.prototux.nothingeven.device.g2.surface.firstThatApplies
import net.prototux.nothingeven.device.g2.ring.G2RingPort
import net.prototux.nothingeven.device.g2.ring.RingRegistrationPort
import net.prototux.nothingeven.device.g2.teleprompt.G2TeleprompterPort
import net.prototux.nothingeven.device.g2.terminal.G2TerminalPort
import net.prototux.nothingeven.device.g2.transcribe.G2TranscribePort
import net.prototux.nothingeven.device.g2.translate.G2TranslatePort
import net.prototux.nothingeven.device.g2.transport.G2Host
import net.prototux.nothingeven.device.g2.transport.G2Reply
import net.prototux.nothingeven.device.g2.transport.G2Request
import net.prototux.nothingeven.device.g2.transport.G2Transport

class G2DriverConfig(
    /** The platform's UTC offset at an instant (time sync, notification dates, schedule times). */
    val utcOffset: (Instant) -> Duration,
    /** Feeds the link engine; must never jump (watchdog, rate limits). */
    val engineClock: Clock = MonotonicClock(),
    /** Wall time for what the glasses display or store. */
    val wallClock: Clock = Clock.System,
    /** How long a port call waits for the glasses' reply. Unverified on hardware; official acks take < 0.6 s. */
    val portTimeout: Duration = 5.seconds,
    val log: (String) -> Unit = {},
    /**
     * How the link host waits for `LinkEngine.nextDeadline()`. Tests pass the sim's Doze-stretched `DozeTimer.sleep`
     * to reproduce g2cc fix 11 end to end.
     */
    val sleep: suspend (Duration) -> Unit = { delay(it) },
    /** Every [LinkMetric], called on the link host's actor: must return at once (e.g. `LinkMetricRecorder.sink`). */
    val metrics: (LinkMetric) -> Unit = {},
    /** Decodes the microphone's LC3; null (no native decoder in this build) leaves the glasses without [MicPort]. */
    val lc3: Lc3DecoderFactory? = null,
    /** `[navigation] sign_offset` (v1): shifts the turn-icon table, read on every guidance frame (`RoadSigns`). */
    val navigationSignOffset: () -> Int = { 0 },
    /** The opt-in frame trace for the debug bundle (off unless the user turns it on). */
    val frameTrace: FrameTrace? = null,
)

/**
 * [GlassesDriver] for the Even G2: two lenses on one [LinkEngine], right lens primary. Ports so far: text
 * (one EvenHub page), notifications, dashboard, settings, the menu, ring registration, Even AI and the P5 native
 * apps (Navigate, Conversate, Terminal, QuickList, notes, Translate, Transcribe, Teleprompt) and the P7 OTA port
 * (sends only to the simulator, see `G2OtaPort`); the others return null. [openSurface] draws EvenHub pages
 * (`EvenHubSurface`, P8 plugins).
 */
class G2Driver(
    private val central: BleCentral,
    private val pairing: PairingStore,
    private val unknownLog: UnknownLog,
    private val config: G2DriverConfig,
) : GlassesDriver {
    override val model: GlassesModel = GlassesModel.G2

    private val capsState = MutableStateFlow(
        Capabilities(GlassesModel.G2, ports = if (config.lc3 != null) PORT_KEYS + MicPort else PORT_KEYS, surfaces = true),
    )
    override val caps: StateFlow<Capabilities> = capsState.asStateFlow()

    private val statusState = MutableStateFlow(GlassesStatus())
    override val status: StateFlow<GlassesStatus> = statusState.asStateFlow()

    private val eventFlow = MutableSharedFlow<GlassesEvent>(extraBufferCapacity = EVENT_BUFFER)
    override val events: Flow<GlassesEvent> = eventFlow.asSharedFlow()

    @kotlin.concurrent.Volatile
    private var host: G2Host? = null

    @kotlin.concurrent.Volatile
    private var ring: BdAddr? = null

    /** Routes port and step traffic to the running host; fails fast while [run] is not active. */
    private val transport = object : G2Transport {
        override suspend fun send(request: G2Request): G2Reply =
            host?.send(request) ?: G2Reply.Failed(PortResult.NotConnected)
    }

    private val ringPort = G2RingPort(transport, config.portTimeout) { ring }
    private val settingsPort = G2SettingsPort(transport, config.portTimeout) { ringPort.ring }
    private val notificationPort = G2NotificationPort(transport, config.utcOffset, config.portTimeout, log = config.log)
    private val dashboardPort = G2DashboardPort(transport, config.wallClock, config.utcOffset, config.portTimeout, config.log)
    private val menuPort = G2MenuPort(transport, config.portTimeout)
    private val textPort = G2TextPort(transport, config.portTimeout) { mode -> host?.setMode(mode) }

    /** Phone-drawn pages (plugins); one Hub page at a time, so opening one clears the text port's. */
    private val pages = EvenHubPages(
        transport, config.portTimeout, eventFlow,
        onMode = { mode -> host?.setMode(mode) },
        beforeOpen = { if (textPort.pageUp) textPort.clear() },
        log = config.log,
    )
    private val evenAiPort = G2EvenAiPort(transport, config.portTimeout, config.engineClock::now, config.sleep, config.log)
    private val translatePort = G2TranslatePort(transport, config.portTimeout, config.sleep, config.log)
    private val transcribePort = G2TranscribePort(transport, config.portTimeout, config.sleep, config.log)
    private val teleprompterPort = G2TeleprompterPort(transport, config.portTimeout, config.sleep, config.log)
    private val navigationPort = G2NavigationPort(transport, config.portTimeout, config.sleep, config.log, config.navigationSignOffset)
    private val conversatePort = G2ConversatePort(transport, config.portTimeout, config.sleep, config.log)
    private val quickListPort = G2QuickListPort(transport, config.portTimeout, config.log)
    private val notePort = G2NotePort(transport, config.portTimeout, config.log)
    private val terminalPort = G2TerminalPort(transport, config.portTimeout, config.sleep, config.log)

    // The target follows the radio: only the simulator's central makes this port send its placeholder frames.
    private val otaPort = G2OtaPort(transport, flashTargetOf(central), config.portTimeout, config.log)

    private val mic = config.lc3?.let { G2Mic(transport, it, config.portTimeout, config.log) }

    private val ports: Map<PortKey<*>, Port> = listOfNotNull(mic?.let { MicPort to it }).toMap() + mapOf(
        TextPort to textPort,
        NotificationPort to notificationPort,
        DashboardPort to dashboardPort,
        SettingsPort to settingsPort,
        MenuPort to menuPort,
        RingRegistrationPort to ringPort,
        EvenAiPort to evenAiPort,
        NavigationPort to navigationPort,
        ConversatePort to conversatePort,
        TerminalPort to terminalPort,
        QuickListPort to quickListPort,
        NotePort to notePort,
        TranslatePort to translatePort,
        TranscribePort to transcribePort,
        TeleprompterPort to teleprompterPort,
        OtaPort to otaPort,
    )

    private val init = InitSequence(transport, config.wallClock, config.utcOffset) { ring }

    private val steps = StepRunner(
        init.actions() + mapOf(
            G2Steps.NOTIFICATION_CTRL to notificationPort.reviveControl,
            G2Steps.NOTIFICATION_WHITELIST to notificationPort.reviveWhitelist,
            G2Steps.DASHBOARD to dashboardPort.reviveDashboard,
            G2Steps.MENU to menuPort.reviveMenu,
            G2Steps.HUB_RELAYOUT to firstThatApplies(pages.reviveLayout, textPort.reviveLayout),
            // Replaces the init sequence's ring step: a ring registered at run time is re-sent too.
            G2Steps.RING_REGISTER to ringPort.reviveRegistration,
            G2Steps.MIC to (mic?.reviveMic ?: NO_MIC),
        ),
        config.log,
    )

    private val router = InboundRouter(
        status = statusState,
        settings = settingsPort,
        text = textPort,
        dashboard = dashboardPort,
        unknownLog = unknownLog,
        emit = { eventFlow.emit(it) },
        setMode = { mode: LinkMode -> host?.setMode(mode) },
        wallClock = config.wallClock,
        monotonic = config.engineClock,
        log = config.log,
        evenAi = evenAiPort::onInbound,
        navigation = navigationPort::onInbound,
        conversate = conversatePort::onInbound,
        terminal = terminalPort::onInbound,
        quickList = quickListPort::onInbound,
        note = notePort::onInbound,
        translate = translatePort::onInbound,
        transcribe = transcribePort::onInbound,
        teleprompt = teleprompterPort::onInbound,
        binary = otaPort::onInbound,
        surfacePage = pages,
    )

    /** Returns at once when no G2 is paired: pairing a freshly reset G2 is the onboarding flow's job (D12). */
    override suspend fun run() {
        val p = pairing.load()
        val left = p?.lenses?.get(Lens.Left)
        val right = p?.lenses?.get(Lens.Right)
        if (p == null || p.model != GlassesModel.G2 || left == null || right == null) {
            config.log("G2: nothing paired, not connecting")
            return
        }
        ring = p.ring
        val engine = LinkEngine(G2LinkConfig.policy, G2LinkConfig.heartbeat, G2LinkConfig.probe)
        val delegate = G2HostDelegate(
            statusState, router, steps, textPort, init::timeSyncProbe, config.log, config.metrics, { mic?.feed(it) }, pages::probe,
        )
        val h = G2Host(central, config.engineClock, engine, delegate, config.sleep, config.frameTrace)
        host = h
        try {
            coroutineScope {
                // The ports' own loops (glasses requests, heartbeats), for as long as the lenses are linked.
                val loops = listOf(
                    dashboardPort::serveGlassesRequests, evenAiPort::run, navigationPort::run, conversatePort::run,
                    terminalPort::run, quickListPort::run, notePort::run, translatePort::run, transcribePort::run,
                    teleprompterPort::run,
                ).map { loop -> launch { loop() } }
                try {
                    h.run(mapOf(Lens.Left to left, Lens.Right to right))
                } finally {
                    loops.forEach { it.cancel() }
                }
            }
        } finally {
            host = null
            statusState.update { it.copy(links = emptyMap()) }
        }
    }

    @Suppress("UNCHECKED_CAST")
    override fun <P : Port> port(key: PortKey<P>): P? = ports[key] as P?

    override suspend fun openSurface(spec: SurfaceSpec): OpenResult = pages.open(spec)

    private companion object {
        val PORT_KEYS: Set<PortKey<*>> = setOf(
            TextPort, NotificationPort, DashboardPort, SettingsPort, MenuPort, RingRegistrationPort, EvenAiPort,
            NavigationPort, ConversatePort, TerminalPort, QuickListPort, NotePort, TranslatePort, TranscribePort,
            TeleprompterPort, OtaPort,
        )

        val NO_MIC: StepAction = { StepOutcome.Skipped("no microphone decoder in this build") }

        /** Events beyond this wait for a slow collector (emit suspends; nothing is dropped). */
        const val EVENT_BUFFER = 64
    }
}
