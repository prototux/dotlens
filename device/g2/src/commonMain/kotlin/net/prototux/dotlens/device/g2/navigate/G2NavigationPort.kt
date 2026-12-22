package net.prototux.dotlens.device.g2.navigate

import g2.navigation.Navigation_Cmd_list
import g2.navigation.navigation_main_msg_ctx
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.prototux.dotlens.core.device.Lens
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.navigate.Destination
import net.prototux.dotlens.core.device.navigate.Gray4Image
import net.prototux.dotlens.core.device.navigate.Guidance
import net.prototux.dotlens.core.device.navigate.MapSize
import net.prototux.dotlens.core.device.navigate.NavigationPort
import net.prototux.dotlens.core.device.navigate.NavigationRequest
import net.prototux.dotlens.core.link.FramePurpose
import net.prototux.dotlens.device.g2.protocol.Inbound
import net.prototux.dotlens.device.g2.transport.G2Reply
import net.prototux.dotlens.device.g2.transport.G2Request
import net.prototux.dotlens.device.g2.transport.G2Transport
import net.prototux.dotlens.device.g2.transport.ReplyKey
import net.prototux.dotlens.device.g2.transport.toPortResult
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * [NavigationPort] on the G2's native Navigate (SID 8, `PROTOCOL_NATIVE.md` §7), on the right lens. Between
 * [start] and [stop] (or the wearer leaving) [run] sends APP_SEND_HEARTBEAT_CMD every [HEARTBEAT], unacked, as
 * v1 did (`native/navigation.py`, 5 s). [signOffset] is v1's `[navigation] sign_offset` ([RoadSigns]).
 * Maps go out as raw 4-bit BMPs in fragments ([MapFragments]), each waiting for its echo.
 */
class G2NavigationPort(
    private val transport: G2Transport,
    private val timeout: Duration,
    private val sleep: suspend (Duration) -> Unit,
    private val log: (String) -> Unit = {},
    /** Read on every guidance frame, so a config change applies to the next one. */
    private val signOffset: () -> Int = { 0 },
    /** `mini_map_msg.miniMapBorderEn`; v1 sent it on. */
    private val miniMapBorder: Boolean = true,
) : NavigationPort {
    private val requestFlow = MutableSharedFlow<NavigationRequest>(extraBufferCapacity = REQUEST_BUFFER)
    override val requests: Flow<NavigationRequest> = requestFlow.asSharedFlow()

    override val miniMapSize: MapSize = MapFragments.MINI
    override val overviewMapSize: MapSize = MapFragments.OVERVIEW

    /** Map sends are not interleaved: a fragment run would otherwise mix sessions. */
    private val mapLock = Mutex()

    @Volatile
    private var active = false

    private var mapSession = 0

    /** Called by the inbound router for every Navigate frame; only the right lens's notifies count. */
    fun onInbound(lens: Lens, notify: Boolean, p: navigation_main_msg_ctx) {
        if (!notify || lens != Lens.Right) return
        val request = NavigationInbound.request(p) ?: return
        if (request == NavigationRequest.Exited) active = false
        if (!requestFlow.tryEmit(request)) log("navigation: request queue full, $request dropped")
    }

    /** Keeps an open session alive; must run while the driver runs. */
    suspend fun run() {
        while (true) {
            sleep(HEARTBEAT)
            if (active) {
                val r = transport.send(request(FramePurpose.Content, ReplyKey.None) { NavigationMessages.simple(it, Navigation_Cmd_list.APP_SEND_HEARTBEAT_CMD) })
                if (r is G2Reply.Failed) {
                    log("navigation: heartbeat ${r.result}")
                    // The session ended with the link; the next connection starts its own.
                    if (r.result == PortResult.NotConnected) active = false
                }
            }
        }
    }

    override suspend fun start(): PortResult =
        simple(Navigation_Cmd_list.APP_REQUEST_START_UP).also { if (it == PortResult.Ok) active = true }

    override suspend fun guidance(g: Guidance): PortResult =
        send { NavigationMessages.basicInfo(it, g, RoadSigns.code(g.sign, signOffset())) }

    override suspend fun miniMap(map: Gray4Image, rotationDeg: Int): PortResult {
        val bmp = Bmp4.encode(map)
        if (bmp.size > MapFragments.MINI_BUFFER_BYTES) return tooBig("mini", bmp.size, MapFragments.MINI_BUFFER_BYTES)
        val rotation = ((rotationDeg % FULL_TURN) + FULL_TURN) % FULL_TURN
        return fragments(bmp, MapFragments.MINI_FRAGMENT_BYTES) { id, f -> NavigationMessages.miniMap(id, f, rotation, miniMapBorder) }
    }

    override suspend fun overviewMap(map: Gray4Image): PortResult {
        val bmp = Bmp4.encode(map)
        if (bmp.size > MapFragments.OVERVIEW_BUFFER_BYTES) return tooBig("overview", bmp.size, MapFragments.OVERVIEW_BUFFER_BYTES)
        return fragments(bmp, MapFragments.OVERVIEW_FRAGMENT_BYTES, NavigationMessages::maxMap)
    }

    override suspend fun recalculating(): PortResult = simple(Navigation_Cmd_list.APP_REQUEST_RECALCULATING_LOCATION_START)

    override suspend fun arrived(): PortResult = simple(Navigation_Cmd_list.APP_REQUEST_NAVIGATION_COMPLETE)

    override suspend fun error(message: String): PortResult = send { NavigationMessages.error(it, message) }

    override suspend fun destinations(list: List<Destination>): PortResult =
        if (list.isEmpty()) {
            simple(Navigation_Cmd_list.APP_RESPONSE_LOCATION_NONE)
        } else {
            send { NavigationMessages.locationList(it, list) }
        }

    override suspend fun stop(): PortResult {
        active = false
        return simple(Navigation_Cmd_list.APP_REQUEST_EXIT)
    }

    private suspend fun fragments(bmp: ByteArray, size: Int, build: (Int, MapFragment) -> ByteArray): PortResult =
        mapLock.withLock {
            mapSession = mapSession % MAX_SESSION + 1
            for (f in MapFragments.split(bmp, mapSession, size)) {
                val r = send { build(it, f) }
                if (r != PortResult.Ok) return@withLock r
            }
            PortResult.Ok
        }

    private suspend fun simple(cmd: Navigation_Cmd_list): PortResult = send { NavigationMessages.simple(it, cmd) }

    private suspend fun send(build: (Int) -> ByteArray): PortResult =
        result(transport.send(request(FramePurpose.Content, ReplyKey.MsgId, build)))

    private fun request(purpose: FramePurpose, reply: ReplyKey, build: (Int) -> ByteArray) =
        G2Request(SID, Lens.Right, reply = reply, timeout = timeout, purpose = purpose, build = build)

    private fun result(reply: G2Reply): PortResult {
        val body = ((reply as? G2Reply.Replied)?.inbound as? Inbound.Decoded)?.body as? navigation_main_msg_ctx
        val error = body?.let(NavigationInbound::replyError)
        return if (error != null) PortResult.Rejected(error.value, "navigation: $error") else reply.toPortResult()
    }

    private fun tooBig(which: String, size: Int, max: Int): PortResult =
        PortResult.Rejected(null, "navigation: $which map is $size B, the glasses buffer $max B")

    companion object {
        const val SID = 8

        /** v1 `self.every(5.0, ... NAV_HEARTBEAT ...)`. Unverified on hardware whether the glasses need it. */
        val HEARTBEAT: Duration = 5.seconds

        private const val REQUEST_BUFFER = 16
        private const val FULL_TURN = 360
        private const val MAX_SESSION = 255
    }
}
