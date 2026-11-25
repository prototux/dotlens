package net.prototux.nothingeven.core.link.engine

import net.prototux.nothingeven.core.link.ConnectResult
import net.prototux.nothingeven.core.link.HeartbeatBeat
import net.prototux.nothingeven.core.link.HeartbeatKind
import net.prototux.nothingeven.core.link.HeartbeatPlan
import net.prototux.nothingeven.core.link.LinkId
import net.prototux.nothingeven.core.link.LinkInput
import net.prototux.nothingeven.core.link.LinkMode
import net.prototux.nothingeven.core.link.LinkOutput
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

val SYNC = HeartbeatKind("sync")
val HUB_BEAT = HeartbeatKind("hub")

/** The G2 shape from PLAN §2.2 fix 17: `80-00` every 15 s per lens, R 2 s after L; a hub beat only in Hub mode. */
val G2_LIKE_PLAN = HeartbeatPlan(
    listOf(
        HeartbeatBeat(SYNC, L, 15.seconds),
        HeartbeatBeat(SYNC, R, 15.seconds, offset = 2.seconds),
        HeartbeatBeat(HUB_BEAT, L, 5.seconds, mode = LinkMode.Hub),
    ),
)

fun Sim.beatTimes(link: LinkId, kind: HeartbeatKind): List<Instant> =
    log.filter { (_, o) -> o is LinkOutput.Heartbeat && o.link == link && o.kind == kind }.map { it.first }

/** g2cc fix 17: heartbeats from the plan, staggered across lenses, gated by mode and link state. */
class HeartbeatTest {
    @Test
    fun beatsFollowTheSharedGridWithTheLensStagger() {
        val sim = Sim(heartbeat = G2_LIKE_PLAN)
        sim.start(listOf(L, R))
        sim.advance(31.seconds)
        assertEquals(secs(0, 15, 30), sim.beatTimes(L, SYNC))
        assertEquals(secs(2, 17), sim.beatTimes(R, SYNC))
        assertTrue(sim.beatTimes(L, HUB_BEAT).isEmpty(), "the hub beat is off in Native mode")
    }

    @Test
    fun modeChangesArmAndDisarmBeats() {
        val sim = Sim(heartbeat = G2_LIKE_PLAN)
        sim.start(listOf(L, R))
        sim.advance(31.seconds)
        sim.feed(LinkInput.ModeChanged(LinkMode.Hub))
        sim.advance(10.seconds)
        sim.feed(LinkInput.ModeChanged(LinkMode.Native))
        sim.advance(20.seconds)
        assertEquals(secs(35, 40), sim.beatTimes(L, HUB_BEAT))
        assertEquals(secs(0, 15, 30, 45, 60), sim.beatTimes(L, SYNC))
    }

    @Test
    fun aLensThatIsNotReadyGetsNoBeats() {
        val sim = Sim(heartbeat = G2_LIKE_PLAN)
        sim.answerMtu = false
        sim.start(listOf(L, R))
        sim.advance(60.seconds)
        assertTrue(sim.outputs<LinkOutput.Heartbeat>().isEmpty())
        assertEquals(null, sim.engine.nextDeadline(), "nothing to wake up for while negotiating")
    }

    @Test
    fun aLensReadyLateJoinsTheGridInsteadOfStartingItsOwn() {
        val sim = Sim(heartbeat = G2_LIKE_PLAN)
        sim.answerConnect = false
        sim.start(listOf(L, R))
        sim.answerConnect = true
        sim.feed(LinkInput.ConnectDone(L, ConnectResult.Connected(247)))
        sim.advance(7.seconds)
        sim.feed(LinkInput.ConnectDone(R, ConnectResult.Connected(247)))
        sim.advance(25.seconds)
        assertEquals(secs(0, 15, 30), sim.beatTimes(L, SYNC))
        assertEquals(secs(17, 32), sim.beatTimes(R, SYNC))
    }
}
