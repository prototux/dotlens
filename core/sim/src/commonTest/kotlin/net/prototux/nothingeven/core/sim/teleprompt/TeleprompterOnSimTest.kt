package net.prototux.nothingeven.core.sim.teleprompt

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import net.prototux.nothingeven.core.device.PortResult
import net.prototux.nothingeven.core.device.TeleprompterMode
import net.prototux.nothingeven.core.device.TeleprompterPort
import net.prototux.nothingeven.core.device.TeleprompterRequest
import net.prototux.nothingeven.core.device.TeleprompterScript
import net.prototux.nothingeven.core.device.TeleprompterStart
import net.prototux.nothingeven.core.sim.GlassesSim
import net.prototux.nothingeven.core.sim.PbWriter
import net.prototux.nothingeven.core.sim.Req
import net.prototux.nothingeven.core.sim.SimWorld
import net.prototux.nothingeven.core.sim.TestPhone
import net.prototux.nothingeven.core.sim.evenai.EvenAiRig.Companion.STEP
import net.prototux.nothingeven.core.sim.evenai.EvenAiRig.Companion.connected
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** The :device:g2 Teleprompt port against the sim's Teleprompt app, which pulls its pages like the firmware. */
@OptIn(ExperimentalCoroutinesApi::class)
class TeleprompterOnSimTest {
    /** 200 lines of "line N", 20 pages. */
    private val script = (1..200).joinToString("\n") { "line $it" }

    private fun start(mode: TeleprompterMode) = TeleprompterStart(script, mode, wordsPerMinute = 140, countdown = 3.seconds)

    @Test
    fun aGlassesMenuStartPullsThePagesAroundThePosition() = runTest {
        val r = connected()
        val port = assertNotNull(r.driver.port(TeleprompterPort))
        val tp = r.glasses.teleprompter
        val requests = async { port.requests.take(2).toList() }
        runCurrent()
        assertTrue(tp.openFromMenu())
        delay(1.seconds)
        assertEquals(PortResult.Ok, port.list(listOf(TeleprompterScript("3", "Keynote")), TeleprompterMode.Manual))
        assertTrue(tp.select("3"))
        assertEquals(listOf(TeleprompterRequest.ListScripts, TeleprompterRequest.Select("3")), withTimeout(STEP) { requests.await() })
        assertEquals(listOf("3" to "Keynote"), tp.view.value.files)

        assertEquals(PortResult.Ok, port.start(start(TeleprompterMode.Manual)))
        delay(3.seconds)
        val v = tp.view.value
        assertEquals(PrompterState.Running, v.state)
        assertEquals(567, v.settings?.displayWidth)
        // Pages 0-2 were preloaded; the glasses pulled the rest of their window (8 ahead).
        assertEquals((0..8).toSet(), v.pages.keys)
        assertEquals((1..9).map { "line $it" }, v.visible)
        assertEquals(emptyList(), v.problems)

        val scrolled = async { port.requests.first() }
        runCurrent()
        assertTrue(tp.scroll(95))
        assertEquals(TeleprompterRequest.Scrolled(script.indexOf("line 96")), withTimeout(STEP) { scrolled.await() })
        delay(5.seconds)
        assertEquals((96..104).map { "line $it" }, tp.view.value.visible)
    }

    @Test
    fun aiFollowMovesTheGlassesAndClosingEndsTheSession() = runTest {
        val r = connected()
        val port = assertNotNull(r.driver.port(TeleprompterPort))
        val tp = r.glasses.teleprompter
        port.start(start(TeleprompterMode.Ai))
        assertEquals(PortResult.Ok, port.follow(script.indexOf("line 57")))
        delay(3.seconds)
        val v = tp.view.value
        assertEquals(56, v.position)
        assertEquals("line 57", v.visible.first())
        assertEquals(1, v.aiSyncs)
        assertEquals(emptyList(), v.problems)

        val closed = async { port.requests.first() }
        runCurrent()
        assertTrue(tp.close())
        assertEquals(TeleprompterRequest.Closed, withTimeout(STEP) { closed.await() })
        assertTrue(port.follow(0) is PortResult.Rejected)
    }

    @Test
    fun aModeSwitchOnTheGlassesIsAnswered() = runTest {
        val r = connected()
        val port = assertNotNull(r.driver.port(TeleprompterPort))
        port.start(start(TeleprompterMode.Manual))
        val switched = async { port.requests.first() }
        runCurrent()
        r.glasses.teleprompter.requestMode(TeleprompterView.MODE_AI)
        assertEquals(TeleprompterRequest.ModeSwitched(TeleprompterMode.Ai), withTimeout(STEP) { switched.await() })
        delay(1.seconds)
        assertEquals(1, r.glasses.teleprompter.view.value.modeAnswers)
    }

    @Test
    fun v1sTwoLiveBugsAreProblemsInTheSim() = runTest {
        // A raw phone, so the sim's own rules are checked: v1 sent displayWidth 25 and pages with a leading newline.
        val world = SimWorld(backgroundScope, testScheduler.timeSource)
        val glasses = GlassesSim(world)
        val phone = TestPhone(world.central().link(glasses.right.addr))
        phone.connect()
        phone.send(Req.DEV_SETTINGS_TX, Req.auth(1))
        val settings = PbWriter().varint(1, TeleprompterView.MODE_MANUAL).varint(4, 1).varint(5, 2).varint(6, 25).varint(9, 9)
        phone.send(Req.tx(TeleprompterService.SID), PbWriter().varint(1, 1).varint(2, 2).msg(3, PbWriter().varint(1, 1).msg(2, settings)))
        phone.send(Req.tx(TeleprompterService.SID), PbWriter().varint(1, 3).varint(2, 3).msg(5, PbWriter().varint(1, 0).varint(2, 2).string(3, "\nfirst \n")))
        delay(1.seconds)
        assertEquals(listOf("displayWidth 25 is not a pixel width", "page 0 starts with a newline"), glasses.teleprompter.view.value.problems)
        assertEquals(1, phone.repliesTo(TeleprompterService.SID, 2).size)
    }
}
