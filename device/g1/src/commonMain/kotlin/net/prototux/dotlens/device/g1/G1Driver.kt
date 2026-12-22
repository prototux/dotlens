package net.prototux.dotlens.device.g1

import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.prototux.dotlens.core.device.AiTrigger
import net.prototux.dotlens.core.device.Capabilities
import net.prototux.dotlens.core.device.DashboardPort
import net.prototux.dotlens.core.device.DoubleTapAction
import net.prototux.dotlens.core.device.EvenAiPort
import net.prototux.dotlens.core.device.ForwardedInput
import net.prototux.dotlens.core.device.GlassesDriver
import net.prototux.dotlens.core.device.GlassesEvent
import net.prototux.dotlens.core.device.GlassesModel
import net.prototux.dotlens.core.device.GlassesStatus
import net.prototux.dotlens.core.device.HeadLevelStep
import net.prototux.dotlens.core.device.InputSource
import net.prototux.dotlens.core.device.Lens
import net.prototux.dotlens.core.device.NotificationPort
import net.prototux.dotlens.core.device.OpenResult
import net.prototux.dotlens.core.device.PairingStore
import net.prototux.dotlens.core.device.Port
import net.prototux.dotlens.core.device.PortKey
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.SettingChange
import net.prototux.dotlens.core.device.SettingsPort
import net.prototux.dotlens.core.device.SurfaceSpec
import net.prototux.dotlens.core.device.TeleprompterPort
import net.prototux.dotlens.core.device.TeleprompterRequest
import net.prototux.dotlens.core.device.TextPort
import net.prototux.dotlens.core.device.TranscribePort
import net.prototux.dotlens.core.device.TranscribeRequest
import net.prototux.dotlens.core.device.TranslatePort
import net.prototux.dotlens.core.device.TranslateRequest
import net.prototux.dotlens.core.device.UnknownFrame
import net.prototux.dotlens.core.device.UnknownLog
import net.prototux.dotlens.core.device.audio.Lc3DecoderFactory
import net.prototux.dotlens.core.device.audio.MicPort
import net.prototux.dotlens.core.device.navigate.NavigationPort
import net.prototux.dotlens.core.device.notes.QuickNotePort
import net.prototux.dotlens.core.link.BleCentral
import net.prototux.dotlens.core.link.FramePurpose
import net.prototux.dotlens.core.link.HeartbeatKind
import net.prototux.dotlens.core.link.LinkEngine
import net.prototux.dotlens.core.link.LinkId
import net.prototux.dotlens.core.link.LinkMetric
import net.prototux.dotlens.core.link.LinkState
import net.prototux.dotlens.core.link.MonotonicClock
import net.prototux.dotlens.core.link.ProbeKind
import net.prototux.dotlens.core.link.ReviveStep
import net.prototux.dotlens.core.link.WriteStatus
import net.prototux.dotlens.core.link.host.LinkHost
import net.prototux.dotlens.core.link.host.LinkReply
import net.prototux.dotlens.device.g1.ports.G1DashboardPort
import net.prototux.dotlens.device.g1.ports.G1EvenAiPort
import net.prototux.dotlens.device.g1.ports.G1Mic
import net.prototux.dotlens.device.g1.ports.G1NavigationPort
import net.prototux.dotlens.device.g1.ports.G1NotificationPort
import net.prototux.dotlens.device.g1.ports.G1QuickNotePort
import net.prototux.dotlens.device.g1.ports.G1SettingsPort
import net.prototux.dotlens.device.g1.ports.G1TeleprompterPort
import net.prototux.dotlens.device.g1.ports.G1TextPort
import net.prototux.dotlens.device.g1.ports.G1TranscribePort
import net.prototux.dotlens.device.g1.ports.G1TranslatePort

/** The fields mean the same as in the G2's config. */
class G1DriverConfig(
    val utcOffset: (Instant) -> Duration,
    val engineClock: Clock = MonotonicClock(),
    val wallClock: Clock = Clock.System,
    /** How long one arm may take to ack one packet; the demo app allows 2 s for text. */
    val portTimeout: Duration = 2.seconds,
    val log: (String) -> Unit = {},
    val sleep: suspend (Duration) -> Unit = { delay(it) },
    val metrics: (LinkMetric) -> Unit = {},
    val lc3: Lc3DecoderFactory? = null,
)

/**
 * [GlassesDriver] for the Even G1: two arms on one [LinkEngine], simple byte commands, and one app on the
 * lens at a time ([G1Screens]). Every G2-only port is null and there are no phone-drawn surfaces. Written from public
 * sources (docs/provenance.md) and tested against a simulator only.
 */
class G1Driver(
    private val central: BleCentral,
    private val pairing: PairingStore,
    private val unknownLog: UnknownLog,
    private val config: G1DriverConfig,
) : GlassesDriver {
    override val model: GlassesModel = GlassesModel.G1

    private val statusState = MutableStateFlow(GlassesStatus())
    override val status: StateFlow<GlassesStatus> = statusState.asStateFlow()

    private val eventFlow = MutableSharedFlow<GlassesEvent>(extraBufferCapacity = 64)
    override val events: Flow<GlassesEvent> = eventFlow.asSharedFlow()

    @kotlin.concurrent.Volatile
    private var host: LinkHost<G1Request, G1Inbound>? = null

    private val transport = G1Transport(config.portTimeout) { r -> host?.send(r) ?: LinkReply.Failed(WriteStatus.NotConnected) }
    private val screens = G1Screens(transport)
    private val text = G1TextPort(transport, screens)
    private val mic = config.lc3?.let { G1Mic(transport, it, config.log, text::aside) }
    private val evenAi = G1EvenAiPort(transport, screens, config.log)
    private val teleprompter = G1TeleprompterPort(transport, screens, config.log)
    private val translate = G1TranslatePort(transport, screens, mic)
    private val transcribe = G1TranscribePort(transport, screens)
    private val navigation = G1NavigationPort(transport, screens)
    private val dashboard = G1DashboardPort(transport, config.wallClock, config.utcOffset) { screens.current != null }
    private val quickNotes = G1QuickNotePort(transport, screens, config.lc3, config.log)
    private val notifications = G1NotificationPort(transport, config.utcOffset)
    private val settings = G1SettingsPort(transport, screens)

    private val ports: Map<PortKey<*>, Port> = buildMap {
        put(TextPort, text)
        put(EvenAiPort, evenAi)
        put(TeleprompterPort, teleprompter)
        put(TranslatePort, translate)
        put(TranscribePort, transcribe)
        put(NavigationPort, navigation)
        put(DashboardPort, dashboard)
        put(QuickNotePort, quickNotes)
        put(NotificationPort, notifications)
        put(SettingsPort, settings)
        mic?.let { put(MicPort, it) }
    }

    override val caps: StateFlow<Capabilities> =
        MutableStateFlow(Capabilities(GlassesModel.G1, ports = ports.keys, primary = Lens.entries.toSet()))

    @Suppress("UNCHECKED_CAST")
    override fun <P : Port> port(key: PortKey<P>): P? = ports[key] as P?

    override suspend fun openSurface(spec: SurfaceSpec): OpenResult = OpenResult.Failed(PortResult.Unsupported)

    /** Returns at once when no G1 is paired. */
    override suspend fun run() {
        val p = pairing.load()
        val left = p?.lenses?.get(Lens.Left)
        val right = p?.lenses?.get(Lens.Right)
        if (p?.model != GlassesModel.G1 || left == null || right == null) {
            config.log("G1: nothing paired, not connecting")
            return
        }
        try {
            coroutineScope {
                val engine = LinkEngine(G1LinkConfig.policy, G1LinkConfig.heartbeat, G1LinkConfig.probe)
                val codec = G1Codec { lens, bytes -> mic?.feed(lens, bytes) }
                val h = LinkHost(central, config.engineClock, engine, codec, Delegate(this), config.sleep)
                host = h
                val loops = listOf<suspend () -> Unit>(
                    evenAi::run, teleprompter::run, transcribe::run, navigation::run, quickNotes::run, ::pollInfo, ::keepTime, ::onReady,
                ).map { launch { it() } }
                try {
                    h.run(mapOf(G1Links.LEFT to left, G1Links.RIGHT to right))
                } finally {
                    loops.forEach { it.cancel() }
                }
            }
        } finally {
            host = null
            settings.disconnected()
            closeApps()
            statusState.update { it.copy(links = emptyMap()) }
        }
    }

    /** The lens is empty, whatever was on it. True when one of our own apps was. */
    private suspend fun closeApps(): Boolean {
        val native = evenAi.active || teleprompter.active || translate.active || transcribe.active || navigation.active
        screens.lost()
        text.closed()
        evenAi.closed()
        teleprompter.closed()
        translate.closed()
        transcribe.closed()
        navigation.closed()
        quickNotes.closed()
        return native
    }

    /** What the glasses have may have changed while they were away. */
    private suspend fun onReady() = statusState.map { s -> Lens.entries.all { s.links[it] == LinkState.Ready } }.distinctUntilChanged()
        .collectLatest { ready ->
            if (!ready) return@collectLatest
            settings.read()
            readStates()
            text.redraw()
        }

    /** The glasses send these only when they change, and not again after a reconnect. */
    private suspend fun readStates() {
        for (lens in Lens.entries) transport.ask(lens, G1Frames.bytes(G1Op.GET_MODE))?.let { state(it[3]) }
    }

    private suspend fun pollInfo() {
        while (true) {
            for ((lens, state) in statusState.value.links) if (state == LinkState.Ready) {
                transport.ask(lens, G1Frames.deviceInfo())?.let { info(lens, it) }
            }
            delay(if (statusState.value.battery.size < Lens.entries.size) INFO_FIRST else INFO_PERIOD)
        }
    }

    private fun info(lens: Lens, r: G1Inbound) = statusState.update { s ->
        // In either arm's reply: first the right arm's version, then the left one's.
        val versions = mapOf(Lens.Right to VERSION_AT, Lens.Left to VERSION_AT + 3)
            .mapValues { (_, at) -> "${r[at]}.${r[at + 1]}.${r[at + 2]}" }.filterValues { it != "0.0.0" && '-' !in it }
        s.copy(battery = if (r[2] in 0..100) s.battery + (lens to r[2]) else s.battery, firmware = s.firmware + versions)
    }

    private suspend fun keepTime() {
        while (true) {
            delay(CLOCK_PERIOD)
            dashboard.tick()
        }
    }

    /** Worn is the glasses' own guess, from the radio link between the arms. */
    private fun state(code: Int) = when (code) {
        G1Events.WORN -> statusState.update { it.copy(wearing = true, inCase = false) }
        G1Events.NOT_WORN -> statusState.update { it.copy(wearing = false, inCase = false) }
        G1Events.CASE_OPEN, G1Events.CASE_CLOSED -> statusState.update { it.copy(wearing = false, inCase = true) }
        else -> {}
    }

    /** What the link host asks of this driver. [scope] carries work that must not hold up the inbound messages. */
    private inner class Delegate(private val scope: CoroutineScope) : LinkHost.Delegate<G1Request, G1Inbound> {
        private var beats = 0
        private val lastEvent = HashMap<Int, Instant>()

        override fun log(message: String) = config.log(message)
        override fun onMetric(metric: LinkMetric) = config.metrics(metric)

        override fun onState(link: LinkId, from: LinkState, to: LinkState, reason: String?) {
            statusState.update { it.copy(links = it.links + (G1Links.lens(link) to to)) }
            log("[$link] $from -> $to${reason?.let { ": $it" }.orEmpty()}")
        }

        override fun heartbeat(link: LinkId, kind: HeartbeatKind) = beat(link, FramePurpose.Heartbeat)
        override fun probe(link: LinkId, kind: ProbeKind) = beat(link, FramePurpose.Probe)

        private fun beat(link: LinkId, purpose: FramePurpose) =
            G1Request(G1Links.lens(link), G1Frames.heartbeat(beats++ and 0x7F), purpose = purpose)

        override suspend fun revive(link: LinkId, steps: List<ReviveStep>): ReviveStep? {
            val lens = G1Links.lens(link)
            return steps.firstOrNull { step ->
                val r = when (step) {
                    G1Steps.INIT -> transport.revive(lens, listOf(G1Frames.init()))
                    G1Steps.WHITELIST -> notifications.revive(lens)
                    G1Steps.MIC -> mic?.revive(lens) ?: PortResult.Ok
                    else -> PortResult.Unsupported
                }
                if (r != PortResult.Ok) log("[$lens] step ${step.name}: $r")
                // An unanswered command is no reason to give up a link that works: only a lost one ends the revive.
                r == PortResult.NotConnected || r == PortResult.Cancelled
            }
        }

        override suspend fun onInbound(link: LinkId, inbound: G1Inbound) = when (inbound.command) {
            G1Op.EVENT -> event(inbound)
            G1Op.NOTES, G1Op.NEW_RECORDING -> quickNotes.onInbound(inbound)
            else -> {}
        }

        private suspend fun event(e: G1Inbound) {
            when (val code = e[1]) {
                G1Events.CLOSED -> once(code) { if (!closeApps()) eventFlow.emit(ForwardedInput.DoubleClick) }
                G1Events.TAP -> tap(e.lens)
                G1Events.HEAD_UP, G1Events.HEAD_DOWN, G1Events.ARMS_LINKED -> {}
                G1Events.SILENT_ON -> once(code) {
                    settings.silenced(true)
                    closeApps()
                }
                G1Events.SILENT_OFF -> settings.silenced(false)
                G1Events.WORN, G1Events.NOT_WORN -> {
                    state(code)
                    once(code) { eventFlow.emit(GlassesEvent.Wear(code == G1Events.WORN)) }
                }
                G1Events.CASE_OPEN, G1Events.CASE_CLOSED -> state(code)
                G1Events.CHARGING -> statusState.update { it.copy(charging = e[2] == 1) }
                G1Events.BATTERY -> if (e[2] in 0..100) statusState.update { it.copy(battery = it.battery + (e.lens to e[2])) }
                G1Events.CASE_CHARGING -> {}
                G1Events.CASE_BATTERY -> if (e[2] in 0..100) statusState.update { it.copy(caseBattery = e[2]) }
                G1Events.AUTO_BRIGHTNESS -> settings.autoBrightness(e[2] == 1)
                G1Events.AI_START -> once(code) {
                    text.closed()
                    evenAi.opened()
                    eventFlow.emit(AiTrigger(AiTrigger.Kind.LongPress, InputSource.LeftTouchpad))
                }
                G1Events.AI_RELEASED -> once(code) { evenAi.released() }
                G1Events.DASHBOARD_OPEN -> dashboardOpen = true
                G1Events.DASHBOARD_CLOSED -> dashboardOpen = false
                G1Events.SHORTCUT -> once(code) { shortcut() }
                else -> {
                    unknownLog.record(UnknownFrame(config.wallClock.now(), model, e.command, code, statusState.value.firmware[e.lens], e.bytes))
                    eventFlow.emit(GlassesEvent.Unknown(e.command, code, e.bytes))
                }
            }
        }

        private var dashboardOpen = false

        private fun shortcut() {
            when (settings.settings.value?.doubleTap) {
                DoubleTapAction.Translate -> translate.requests.tryEmit(TranslateRequest.Opened)
                DoubleTapAction.Transcribe -> transcribe.requests.tryEmit(TranscribeRequest.Opened)
                DoubleTapAction.Teleprompt -> teleprompter.requests.tryEmit(TeleprompterRequest.ListScripts)
                // A trip needs a destination: the glasses tell the wearer to start it on the phone, as with the official app.
                DoubleTapAction.Navigate -> scope.launch {
                    transport.postBoth(G1Frames.framed(G1Op.CANNOT_START, transport.seq(), NAVIGATE, G1Frames.bytes(1)))
                }
                DoubleTapAction.Dashboard, DoubleTapAction.None, null -> {}
            }
        }

        /** Both arms may report the same event. */
        private inline fun once(code: Int, action: () -> Unit) {
            val now = config.engineClock.now()
            val last = lastEvent.put(code, now)
            if (last == null || now - last > ECHO) action()
        }

        /** The same tap turns pages in the glasses' own apps: left arm back, right arm on. */
        private suspend fun tap(lens: Lens) {
            when {
                // Work that waits for the link must not hold up the messages it waits for.
                settings.levelling -> scope.launch { settings.apply(SettingChange.HeadLevel(HeadLevelStep.Confirm)) }
                evenAi.active -> evenAi.tap(lens)
                teleprompter.active -> scope.launch { teleprompter.tap(lens) }
                text.turns() -> scope.launch { text.turn(lens) }
                dashboardOpen || translate.active || transcribe.active || navigation.active -> {}
                else -> eventFlow.emit(if (lens == Lens.Left) ForwardedInput.ScrollTop else ForwardedInput.ScrollBottom)
            }
        }
    }

    private companion object {
        val INFO_FIRST = 5.seconds
        val INFO_PERIOD = 60.seconds
        val CLOCK_PERIOD = 10.minutes
        val ECHO = 300.milliseconds
        const val VERSION_AT = 7

        /** This function in [G1Op.CANNOT_START]. */
        const val NAVIGATE = 1
    }
}
