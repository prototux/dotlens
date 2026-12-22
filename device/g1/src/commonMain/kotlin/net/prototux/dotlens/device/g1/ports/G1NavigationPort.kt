package net.prototux.dotlens.device.g1.ports

import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import net.prototux.dotlens.core.device.Lens
import net.prototux.dotlens.core.device.PortResult
import net.prototux.dotlens.core.device.navigate.Destination
import net.prototux.dotlens.core.device.navigate.Gray4Image
import net.prototux.dotlens.core.device.navigate.Guidance
import net.prototux.dotlens.core.device.navigate.MapSize
import net.prototux.dotlens.core.device.navigate.NavigationPort
import net.prototux.dotlens.core.device.navigate.NavigationRequest
import net.prototux.dotlens.core.device.navigate.TurnSign
import net.prototux.dotlens.device.g1.G1Frames
import net.prototux.dotlens.device.g1.G1Op
import net.prototux.dotlens.device.g1.G1Screen
import net.prototux.dotlens.device.g1.G1Screens
import net.prototux.dotlens.device.g1.G1Text
import net.prototux.dotlens.device.g1.G1Transport

/**
 * The G1's navigation screen (command 0x0A): turn arrow, road, distances and two maps in three shades. Trips start
 * on the phone; these glasses have no destination list.
 */
internal class G1NavigationPort(private val transport: G1Transport, private val screens: G1Screens) : NavigationPort {
    private val open = MutableStateFlow(false)
    private var last: Guidance? = null
    override val requests = MutableSharedFlow<NavigationRequest>(extraBufferCapacity = 32, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val miniMapSize = MapSize(136, 136)
    override val overviewMapSize = MapSize(488, 136)
    override val turnsMap = false

    val active: Boolean get() = open.value

    override suspend fun start(): PortResult {
        screens.claim(G1Screen.Navigation).let { if (it != PortResult.Ok) return it }
        last = null
        var r = transport.both(frame(START, G1Frames.bytes(1)))
        // The screen stays on its waiting animation until it has both maps, whether the user wants maps or not.
        if (r == PortResult.Ok) r = map(MINI, ByteArray(planes(miniMapSize)))
        if (r == PortResult.Ok) r = map(OVERVIEW, ByteArray(planes(overviewMapSize)))
        if (r == PortResult.Ok) open.value = true else screens.close(G1Screen.Navigation, ::leave)
        return r
    }

    override suspend fun guidance(g: Guidance): PortResult {
        if (!open.value) return PortResult.NotConnected
        if (g == last) return PortResult.Ok
        // The position (four zero bytes) is the arrow on the wide map; ours is drawn into the map.
        val texts = listOf(
            G1Text.label(g.remainingTime, SHORT), G1Text.label(g.remainingDistance, SHORT), G1Text.field(g.road, ROAD),
            G1Text.label(g.distance, SHORT), G1Text.label(g.speed, SHORT),
        )
        val body = texts.fold(G1Frames.bytes(icon(g.sign), 0, 0, 0, 0)) { b, t -> b + t + 0 }
        return transport.both(frame(ROUTE, body)).also { if (it == PortResult.Ok) last = g }
    }

    override suspend fun miniMap(map: Gray4Image, rotationDeg: Int): PortResult = when {
        rotationDeg != 0 -> PortResult.Unsupported
        else -> picture(MINI, map, miniMapSize)
    }

    override suspend fun overviewMap(map: Gray4Image): PortResult = picture(OVERVIEW, map, overviewMapSize)

    override suspend fun recalculating(): PortResult = say("Recalculating...")
    override suspend fun error(message: String): PortResult = say(message)

    override suspend fun arrived(): PortResult =
        if (!open.value) PortResult.NotConnected
        else transport.both(frame(ARRIVED, G1Frames.bytes(1) + G1Text.field("You have arrived", ROAD) + 0))

    override suspend fun destinations(list: List<Destination>): PortResult = PortResult.Unsupported

    override suspend fun stop(): PortResult {
        open.value = false
        return screens.close(G1Screen.Navigation, ::leave)
    }

    fun closed() {
        if (!open.value) return
        open.value = false
        requests.tryEmit(NavigationRequest.Exited)
    }

    suspend fun run(): Nothing = open.collectLatest { isOpen ->
        var beat = 1
        var silent = 0
        while (isOpen) {
            delay(ALIVE_EVERY)
            val answer = transport.ask(Lens.Right, frame(ALIVE, G1Frames.bytes(beat)))?.get(5)
            beat = beat % LAST_BEAT + 1
            silent = if (answer == null) silent + 1 else 0
            if (answer == 0 || silent >= GONE_AFTER) {
                screens.lost()
                closed()
            }
        }
    }

    private suspend fun say(message: String): PortResult {
        val g = last ?: Guidance(TurnSign.Straight, "", "", "", "", "")
        return guidance(g.copy(distance = "", road = message))
    }

    private suspend fun picture(sub: Int, map: Gray4Image, size: MapSize): PortResult = when {
        !open.value -> PortResult.NotConnected
        map.width != size.width || map.height != size.height ->
            PortResult.Rejected(null, "a ${map.width}x${map.height} map where ${size.width}x${size.height} fits")
        else -> map(sub, dim(map) + bright(map))
    }

    private suspend fun map(sub: Int, planes: ByteArray): PortResult {
        val extra = if (sub == OVERVIEW) G1Frames.bytes(0) else ByteArray(0)
        return transport.picture(G1Frames.parts(G1Op.NAVIGATION, sub, planes, MAP_CHUNK, extra) { transport.seq() })
    }

    private fun dim(map: Gray4Image) = G1Bitmap.pack(map) { it >= DIM }
    private fun bright(map: Gray4Image) = G1Bitmap.pack(map) { it >= BRIGHT }
    private fun planes(size: MapSize) = 2 * size.width / 8 * size.height
    private suspend fun leave(): PortResult = transport.both(frame(EXIT, G1Frames.bytes(1)))
    private fun frame(sub: Int, payload: ByteArray) = G1Frames.framed(G1Op.NAVIGATION, transport.seq(), sub, payload)

    /** [TurnSign] is in the order of the glasses' own arrows, which count from 1. */
    private fun icon(sign: TurnSign) = sign.ordinal + 1

    private companion object {
        /** Sub-commands of 0x0A. */
        const val START = 0
        const val ROUTE = 1
        const val MINI = 2
        const val OVERVIEW = 3
        const val ALIVE = 4
        const val EXIT = 5
        const val ARRIVED = 6

        const val SHORT = 23
        const val ROAD = 63
        const val MAP_CHUNK = 185
        const val DIM = 4
        const val BRIGHT = 10
        const val LAST_BEAT = 255
        const val GONE_AFTER = 10
        val ALIVE_EVERY = 1.seconds
    }
}

internal object G1Bitmap {
    /** One bit per pixel, the first pixel in the lowest bit. */
    fun pack(image: Gray4Image, lit: (Int) -> Boolean): ByteArray {
        val stride = (image.width + 7) / 8
        val out = ByteArray(stride * image.height)
        for (y in 0 until image.height) for (x in 0 until image.width) if (lit(image[x, y])) {
            val at = y * stride + x / 8
            out[at] = (out[at].toInt() or (1 shl (x % 8))).toByte()
        }
        return out
    }
}
