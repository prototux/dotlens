package net.prototux.nothingeven.core.link.engine

import net.prototux.nothingeven.core.link.ConnectResult
import net.prototux.nothingeven.core.link.FrameOutcome
import net.prototux.nothingeven.core.link.FramePurpose
import net.prototux.nothingeven.core.link.LinkInput
import net.prototux.nothingeven.core.link.LinkMode
import net.prototux.nothingeven.core.link.LinkOutput
import net.prototux.nothingeven.core.link.LinkState
import net.prototux.nothingeven.core.link.LinkState.Connecting
import net.prototux.nothingeven.core.link.LinkState.Error
import net.prototux.nothingeven.core.link.LinkState.Idle
import net.prototux.nothingeven.core.link.LinkState.Negotiating
import net.prototux.nothingeven.core.link.LinkState.Probing
import net.prototux.nothingeven.core.link.LinkState.Ready
import net.prototux.nothingeven.core.link.LinkState.Recovering
import net.prototux.nothingeven.core.link.LinkState.Reviving
import net.prototux.nothingeven.core.link.ReviveStep
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * g2cc fix 16: one state per link and no side flags. Every edge of the state graph is driven by a scenario
 * below, and no scenario produces an edge outside the graph.
 */
class StateTransitionTest {
    private val revive = ReviveStep("revive")
    private val withSteps = testPolicy().copy(
        initSteps = listOf(ReviveStep("auth")),
        reviveSteps = mapOf(LinkMode.Native to listOf(revive)),
    )

    private val graph = setOf(
        Idle to Connecting,
        Connecting to Negotiating, Connecting to Recovering, Connecting to Error, Connecting to Idle,
        Negotiating to Ready, Negotiating to Reviving, Negotiating to Error, Negotiating to Recovering,
        Negotiating to Idle,
        Reviving to Ready, Reviving to Error, Reviving to Recovering, Reviving to Idle,
        Ready to Probing, Ready to Recovering, Ready to Idle,
        Probing to Ready, Probing to Recovering, Probing to Idle,
        Recovering to Connecting, Recovering to Idle,
        Error to Connecting, Error to Idle,
    )

    private fun stop(sim: Sim) = sim.apply { feed(LinkInput.Stop) }

    private fun probing(ackProbe: Boolean) = Sim().apply {
        start()
        autoAck = { ackProbe && it.purpose == FramePurpose.Probe }
        send(ackKey = 9)
        advance(21.seconds)
    }

    private val scenarios: List<() -> Sim> = listOf(
        { stop(Sim().apply { start() }) },
        { stop(Sim(withSteps).apply { start() }) },
        { stop(Sim(withSteps).apply { reviveFailures[L] = ArrayDeque(listOf(ReviveStep("auth"))); start() }) },
        { stop(Sim(withSteps.copy(initRetries = 0)).apply { reviveFailures[L] = ArrayDeque(listOf(ReviveStep("auth"))); start() }) },
        {
            Sim(withSteps).apply {
                start()
                advance(30.seconds)
                reviveFailures[L] = ArrayDeque(listOf(revive))
                lose()
            }
        },
        { stop(Sim().apply { connectResults[L] = ArrayDeque(listOf(ConnectResult.Failed(10, 133, "x"))); start() }) },
        {
            Sim().apply {
                connectResults[L] = ArrayDeque(listOf(ConnectResult.MissingCharacteristics(setOf(TX))))
                start()
                start()
            }
        },
        { Sim().apply { mtuResults[L] = ArrayDeque(listOf(23, 23)); start() } },
        { Sim().apply { answerMtu = false; start(); lose() } },
        { stop(Sim().apply { answerMtu = false; start() }) },
        { Sim(withSteps).apply { answerRevive = false; start(); lose() } },
        { stop(Sim(withSteps).apply { answerRevive = false; start() }) },
        { stop(Sim().apply { answerConnect = false; start() }) },
        { probing(ackProbe = true) },
        { probing(ackProbe = false).apply { advance(3.seconds) } },
        { stop(probing(ackProbe = false)) },
    )

    @Test
    fun everyEdgeOfTheGraphIsDrivenAndNoOtherOccurs() {
        val seen = scenarios.flatMap { it().transitions() }.toSet()
        assertEquals(emptySet(), seen - graph, "edges outside the graph")
        assertEquals(emptySet(), graph - seen, "edges no scenario drives")
        assertEquals(LinkState.entries.toSet(), seen.flatMap { listOf(it.first, it.second) }.toSet())
    }

    @Test
    fun everyChangeIsReportedWithAReason() {
        val changes = scenarios.flatMap { it().outputs<LinkOutput.StateChanged>() }
        assertTrue(changes.all { !it.reason.isNullOrBlank() })
        assertTrue(changes.all { it.from != it.to })
    }

    @Test
    fun stopFromAnyStateEndsIdleWithEveryFrameCancelled() {
        val sim = Sim()
        sim.start()
        sim.autoAck = { false }
        val awaited = sim.send(ackKey = 1)
        val queued = sim.send()
        sim.feed(LinkInput.Stop)
        assertEquals(Idle, sim.state())
        assertEquals(FrameOutcome.Cancelled, sim.outcome(awaited))
        assertEquals(FrameOutcome.Cancelled, sim.outcome(queued))
        assertEquals(null, sim.engine.nextDeadline())
        sim.start()
        assertEquals(Ready, sim.state(), "a stopped link starts again")
    }

    @Test
    fun anUnknownLinkIsIdle() {
        assertEquals(Idle, Sim().state(R))
    }
}
