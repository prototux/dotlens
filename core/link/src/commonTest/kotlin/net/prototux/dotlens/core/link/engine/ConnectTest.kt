package net.prototux.dotlens.core.link.engine

import net.prototux.dotlens.core.link.ConnectResult
import net.prototux.dotlens.core.link.FrameOutcome
import net.prototux.dotlens.core.link.LinkInput
import net.prototux.dotlens.core.link.LinkMetric
import net.prototux.dotlens.core.link.LinkOutput
import net.prototux.dotlens.core.link.LinkState
import net.prototux.dotlens.core.link.LinkState.Connecting
import net.prototux.dotlens.core.link.LinkState.Idle
import net.prototux.dotlens.core.link.LinkState.Negotiating
import net.prototux.dotlens.core.link.LinkState.Ready
import net.prototux.dotlens.core.link.LinkState.Recovering
import net.prototux.dotlens.core.link.RecoveryCause
import net.prototux.dotlens.core.link.WriteStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** g2cc fixes 1 (MTU guard), 4 (connect retry loop for one-shot adapters) and 14 (cached-address reconnect). */
class ConnectTest {
    private fun failedOnce() = ConnectResult.Failed(1, null, "le-connection-abort-by-local")

    @Test
    fun startNegotiatesMtuAndTunesThenIsReady() {
        val sim = Sim()
        sim.start()
        assertEquals(listOf(Idle to Connecting, Connecting to Negotiating, Negotiating to Ready), sim.transitions())
        val connect = LinkOutput.Connect(L, ADDR.getValue(L), testPolicy().connect)
        assertEquals(listOf(connect), sim.outputs<LinkOutput.Connect>())
        assertEquals(listOf(LinkOutput.RequestMtu(L, 247)), sim.outputs<LinkOutput.RequestMtu>())
        assertEquals(1, sim.outputs<LinkOutput.Tune>().size)
        assertEquals(listOf(LinkMetric.MtuNegotiated(L, 247)), sim.metrics<LinkMetric.MtuNegotiated>())
    }

    @Test
    fun aShortMtuIsRetriedOnce() {
        val sim = Sim()
        sim.mtuResults[L] = ArrayDeque(listOf(23, 247))
        sim.start()
        assertEquals(2, sim.outputs<LinkOutput.RequestMtu>().size)
        assertEquals(Ready, sim.state())
    }

    @Test
    fun aShortMtuAfterTheRetryFailsLoudly() {
        // v1 GattDevice.kt:104 wrapped requestMtu in runCatching and carried on at whatever MTU it had.
        val sim = Sim()
        sim.mtuResults[L] = ArrayDeque(listOf(23, 23))
        sim.start()
        assertEquals(LinkState.Error, sim.state())
        assertEquals(2, sim.outputs<LinkOutput.RequestMtu>().size)
        assertEquals(1, sim.outputs<LinkOutput.Disconnect>().size)
        val last = sim.outputs<LinkOutput.StateChanged>().last()
        assertTrue(last.reason.orEmpty().contains("MTU 23"), "reason was '${last.reason}'")
        assertEquals(FrameOutcome.Failed(WriteStatus.NotConnected), sim.outcome(sim.send()))
        sim.advance(60.seconds)
        assertTrue(sim.outputs<LinkOutput.Reconnect>().isEmpty(), "Error waits for the user, it does not loop")
    }

    @Test
    fun aLinkLostDuringTheMtuExchangeRecoversInsteadOfFailing() {
        val sim = Sim()
        sim.mtuResults[L] = ArrayDeque(listOf(null))
        sim.start()
        assertEquals(LinkState.Recovering, sim.state())
        sim.advance(11.seconds)
        assertEquals(Ready, sim.state(), "it reconnects by itself")
    }

    @Test
    fun noRetryWhenThePolicyAllowsNone() {
        val sim = Sim(testPolicy().copy(mtuRetries = 0))
        sim.mtuResults[L] = ArrayDeque(listOf(23))
        sim.start()
        assertEquals(1, sim.outputs<LinkOutput.RequestMtu>().size)
        assertEquals(LinkState.Error, sim.state())
    }

    @Test
    fun oneShotAdapterConnectIsRetriedTenTimesFiveHundredMsApart() {
        val sim = Sim()
        sim.connectResults[L] = ArrayDeque(List<ConnectResult>(9) { failedOnce() } + ConnectResult.Connected(247))
        sim.start()
        sim.advance(10.seconds)
        assertEquals(secs(0, 0.5, 1, 1.5, 2, 2.5, 3, 3.5, 4, 4.5), sim.timesOf<LinkOutput.Connect>())
        assertEquals(listOf(Idle to Connecting, Connecting to Negotiating, Negotiating to Ready), sim.transitions())
    }

    @Test
    fun anExhaustedConnectLoopRecoversAfterTheRateLimit() {
        val sim = Sim()
        sim.connectResults[L] = ArrayDeque(List<ConnectResult>(10) { failedOnce() })
        sim.start()
        sim.advance(15.seconds)
        assertEquals(10, sim.outputs<LinkOutput.Connect>().size)
        assertEquals(secs(10), sim.timesOf<LinkOutput.Reconnect>())
        assertEquals(RecoveryCause.ConnectFailed, sim.outputs<LinkOutput.Reconnect>().single().cause)
        assertEquals(Ready, sim.state())
        assertTrue(sim.metrics<LinkMetric.Reconnected>().isEmpty(), "a link that never came up is not a reconnect")
    }

    @Test
    fun anAdapterThatRetriedItselfGetsNoExtraAttempts() {
        val sim = Sim()
        sim.connectResults[L] = ArrayDeque(listOf(ConnectResult.Failed(10, 133, "GATT_ERROR")))
        sim.start()
        assertEquals(Recovering, sim.state())
        sim.advance(10.seconds)
        assertEquals(1, sim.outputs<LinkOutput.Connect>().size)
        assertEquals(secs(10), sim.timesOf<LinkOutput.Reconnect>())
    }

    @Test
    fun linkLossReconnectsStraightToTheCachedAddress() {
        val sim = Sim()
        sim.start()
        sim.advance(30.seconds)
        sim.lose()
        val expected = LinkOutput.Reconnect(L, ADDR.getValue(L), testPolicy().connect, RecoveryCause.LinkLost)
        assertEquals(listOf(expected), sim.outputs<LinkOutput.Reconnect>())
        assertEquals(secs(30), sim.timesOf<LinkOutput.Reconnect>())
        assertEquals(Ready, sim.state())
    }

    @Test
    fun missingCharacteristicsIsAnErrorAndReleasesTheLink() {
        val sim = Sim()
        sim.connectResults[L] = ArrayDeque(listOf(ConnectResult.MissingCharacteristics(setOf(TX))))
        sim.start()
        assertEquals(LinkState.Error, sim.state())
        assertEquals(1, sim.outputs<LinkOutput.Disconnect>().size)
    }

    @Test
    fun anUnavailableAdapterIsRetriedRateLimitedUntilItIsBack() {
        // Bluetooth toggled off and on (rfkill, suspend, airplane mode) must not need a driver restart.
        val sim = Sim()
        val off = ConnectResult.AdapterUnavailable("bluetooth off")
        sim.connectResults[L] = ArrayDeque(listOf(off, off))
        sim.start()
        assertEquals(Recovering, sim.state())
        sim.advance(25.seconds)
        assertEquals(secs(10, 20), sim.timesOf<LinkOutput.Reconnect>())
        assertTrue(sim.outputs<LinkOutput.Disconnect>().isEmpty(), "there was no link to release")
        assertEquals(Ready, sim.state())
    }

    @Test
    fun startIgnoresLinksAlreadyRunning() {
        val sim = Sim()
        sim.start()
        sim.start()
        assertEquals(1, sim.outputs<LinkOutput.Connect>().size)
    }

    @Test
    fun aConnectFinishingAfterStopIsReleased() {
        val sim = Sim()
        sim.answerConnect = false
        sim.start()
        sim.feed(LinkInput.Stop)
        assertEquals(Idle, sim.state())
        assertEquals(1, sim.outputs<LinkOutput.Disconnect>().size)
        sim.feed(LinkInput.ConnectDone(L, ConnectResult.Connected(247)))
        assertEquals(Idle, sim.state())
        assertEquals(2, sim.outputs<LinkOutput.Disconnect>().size)
    }
}
