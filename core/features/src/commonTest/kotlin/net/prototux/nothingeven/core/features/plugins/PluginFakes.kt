package net.prototux.nothingeven.core.features.plugins

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.takeWhile
import net.prototux.nothingeven.core.device.Capabilities
import net.prototux.nothingeven.core.device.Container
import net.prototux.nothingeven.core.device.ContainerSurface
import net.prototux.nothingeven.core.device.ForwardedInput
import net.prototux.nothingeven.core.device.GlassesDriver
import net.prototux.nothingeven.core.device.GlassesEvent
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.OpenResult
import net.prototux.nothingeven.core.device.Port
import net.prototux.nothingeven.core.device.PortKey
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.SurfaceSize
import net.prototux.nothingeven.core.device.SurfaceSpec
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** A page that records what was drawn; every call takes [latency], like an ack. */
class FakeSurface(val spec: SurfaceSpec, private val latency: Duration = 50.milliseconds) : ContainerSurface {
    val texts = mutableMapOf<Int, String>()
    val images = mutableMapOf<Int, ByteArray>()
    var imagePushes = 0
    var closed = false
    private val gestures = MutableSharedFlow<ForwardedInput?>(extraBufferCapacity = 16)
    private val closedByGlasses = MutableStateFlow(false)

    override val size = SurfaceSize(576, 288)

    override val input: Flow<ForwardedInput> = flow {
        gestures.takeWhile { it != null }.collect { emit(it!!) }
        emit(ForwardedInput.SystemExit)
    }

    /** The wearer gestures on the page (once the host listens: the page has no buffer before that). */
    suspend fun gesture(e: ForwardedInput) {
        gestures.subscriptionCount.first { it > 0 }
        gestures.emit(e)
    }

    /** The wearer leaves the page on the glasses. */
    suspend fun closeOnGlasses() {
        gestures.subscriptionCount.first { it > 0 }
        closedByGlasses.value = true
        gestures.emit(null)
    }

    override suspend fun layout(containers: List<Container>) = call { PortResult.Ok }

    override suspend fun text(id: Int, text: String) = call { texts[id] = text }

    override suspend fun image(id: Int, gray4: ByteArray) = call {
        images[id] = gray4
        imagePushes++
    }

    override suspend fun close(): PortResult {
        closed = true
        return PortResult.Ok
    }

    private suspend fun call(block: () -> Unit): PortResult {
        if (closed || closedByGlasses.value) return PortResult.Rejected(null, "closed")
        delay(latency)
        block()
        return PortResult.Ok
    }
}

/** Glasses that open [FakeSurface]s, or answer [openAnswer] when it is set. */
class SurfaceDriver(surfaces: Boolean = true, ports: Set<PortKey<*>> = emptySet()) : GlassesDriver {
    override val model = GlassesModel.G2
    override val caps = MutableStateFlow(Capabilities(GlassesModel.G2, ports = ports, surfaces = surfaces))
    override val status = MutableStateFlow(GlassesStatus())
    override val events = MutableSharedFlow<GlassesEvent>(extraBufferCapacity = 16)
    val opened = MutableStateFlow<List<FakeSurface>>(emptyList())
    var openAnswer: PortResult? = null

    override suspend fun run(): Unit = awaitCancellation()

    override fun <P : Port> port(key: PortKey<P>): P? = null

    override suspend fun openSurface(spec: SurfaceSpec): OpenResult {
        openAnswer?.let { return OpenResult.Failed(it) }
        val s = FakeSurface(spec)
        opened.value = opened.value + s
        return OpenResult.Opened(s)
    }

    suspend fun surface(n: Int = 0): FakeSurface = opened.first { it.size > n }[n]
}
