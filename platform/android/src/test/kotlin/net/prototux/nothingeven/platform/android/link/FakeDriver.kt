package net.prototux.nothingeven.platform.android.link

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import net.prototux.nothingeven.core.device.Capabilities
import net.prototux.nothingeven.core.device.GlassesDriver
import net.prototux.nothingeven.core.device.GlassesEvent
import net.prototux.nothingeven.core.device.GlassesModel
import net.prototux.nothingeven.core.device.GlassesStatus
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.OpenResult
import net.prototux.nothingeven.core.device.Port
import net.prototux.nothingeven.core.device.PortKey
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.SurfaceSpec
import net.prototux.nothingeven.core.link.LinkState

/** A driver whose [run] does what the test scripts: each call takes the next step (the last repeats). */
internal class FakeDriver(private vararg val steps: Step) : GlassesDriver {
    enum class Step { Return, Throw, Hang }

    var runs = 0
        private set

    private val statusFlow = MutableStateFlow(GlassesStatus())
    override val model = GlassesModel.G2
    override val caps: StateFlow<Capabilities> = MutableStateFlow(Capabilities(GlassesModel.G2))
    override val status: StateFlow<GlassesStatus> = statusFlow
    override val events: Flow<GlassesEvent> = emptyFlow()

    fun links(left: LinkState, right: LinkState) {
        statusFlow.value = statusFlow.value.copy(links = mapOf(Lens.Left to left, Lens.Right to right))
    }

    override suspend fun run() {
        val step = steps.getOrElse(runs) { steps.last() }
        runs++
        when (step) {
            Step.Return -> Unit
            Step.Throw -> throw IllegalStateException("boom")
            Step.Hang -> awaitCancellation()
        }
    }

    override fun <P : Port> port(key: PortKey<P>): P? = null

    override suspend fun openSurface(spec: SurfaceSpec): OpenResult = OpenResult.Failed(PortResult.Unsupported)
}

internal class FakeWakeLock : CpuWakeLock {
    override var held = false
        private set
    var acquisitions = 0
        private set

    override fun acquire() {
        if (!held) acquisitions++
        held = true
    }

    override fun release() {
        held = false
    }
}
