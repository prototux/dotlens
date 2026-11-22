package net.prototux.nothingeven.core.features.plugins.demo

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import net.prototux.nothingeven.core.device.ForwardedInput
import net.prototux.nothingeven.core.device.GestureKind
import net.prototux.nothingeven.core.device.surface.Gray4Canvas
import net.prototux.nothingeven.core.features.plugins.MemoryPluginStore
import net.prototux.nothingeven.core.features.plugins.PluginHost
import net.prototux.nothingeven.core.features.plugins.PluginRegistry
import net.prototux.nothingeven.core.features.plugins.PluginState
import net.prototux.nothingeven.core.features.plugins.SurfaceDriver
import net.prototux.nothingeven.core.providers.ProviderSet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class PongTest {
    @Test
    fun aPlayerWhoFollowsTheBallScoresAndAMissResetsTheScore() {
        val game = PongGame(128, 60)
        repeat(300) {
            follow(game)
            game.tick()
        }
        assertEquals(0, game.misses)
        assertTrue(game.score >= 3, "score ${game.score}")
        val best = game.best
        repeat(300) {
            // Always on the other half of the court from the ball.
            game.move(if (game.ballY > 30) -10 else 10)
            game.tick()
        }
        assertTrue(game.misses > 0)
        assertEquals(0, game.score)
        assertEquals(best, game.best)
    }

    @Test
    fun thePaddleStaysOnTheCourt() {
        val game = PongGame(128, 60)
        game.move(-100)
        assertEquals(0, game.paddleY)
        game.move(100)
        assertEquals(60 - PongGame.PADDLE_H, game.paddleY)
    }

    private fun follow(game: PongGame) {
        val ball = game.ballY + PongGame.BALL / 2
        val paddle = game.paddleY + PongGame.PADDLE_H / 2
        if (ball > paddle + 3) game.move(1) else if (ball < paddle - 3) game.move(-1)
    }

    @Test
    fun nothingMovesWhilePaused() {
        val game = PongGame(128, 60)
        game.togglePause()
        val x = game.ballX
        repeat(10) { game.tick() }
        assertEquals(x, game.ballX)
    }

    @Test
    fun theDrawingShowsThePaddleAndTheBall() {
        val game = PongGame(128, 60)
        val canvas = Gray4Canvas(128, 60)
        game.draw(canvas)
        assertEquals(15, canvas[PongGame.PADDLE_X, game.paddleY])
        assertEquals(15, canvas[game.ballX, game.ballY])
        assertEquals(0, canvas[PongGame.PADDLE_X, game.paddleY - 2])
    }

    @Test
    fun theStatusClockIsLocalTime() {
        val t = Instant.parse("2026-11-22T13:05:09Z")
        assertEquals("14:05:09", PongPlugin.clockText(t, 1.hours))
        assertEquals("23:35:09", PongPlugin.clockText(t, (-13).hours - 30.minutes))
        assertEquals("4.8 fps", PongPlugin.fpsText(4.75))
    }

    @Test
    fun swipesMoveThePaddleOnTheCourtAndADoubleTapQuitsAndKeepsTheBest() = runTest {
        val driver = SurfaceDriver()
        val store = MemoryPluginStore()
        val host = PluginHost(driver, PluginRegistry(listOf(PongPlugin())), ProviderSet.Empty, store, timeSource = testScheduler.timeSource)
        store.put("pong", PongPlugin.BEST, "7")
        backgroundScope.launch { host.run() }
        host.start("pong")
        val page = driver.surface()
        assertEquals(3, page.spec.containers.size)
        delay(5.seconds)
        val before = paddleTop(page.images.getValue(PongPlugin.COURT))
        repeat(3) { page.gesture(ForwardedInput.TextEvent(PongPlugin.STATUS, GestureKind.ScrollBottom)) }
        delay(1.seconds)
        assertEquals(before + 3 * PongGame.PADDLE_STEP, paddleTop(page.images.getValue(PongPlugin.COURT)))
        val status = page.texts.getValue(PongPlugin.STATUS)
        assertTrue("score" in status && "best 7" in status, status)
        assertTrue(page.imagePushes >= 2 * 6, "only ${page.imagePushes} frames in 6 s")
        page.gesture(ForwardedInput.DoubleClick)
        host.states.first { it["pong"] == PluginState.Stopped && page.closed }
        assertEquals("7", store.get("pong", PongPlugin.BEST))
    }

    /** The first lit row of the paddle's column in a packed court image. */
    private fun paddleTop(packed: ByteArray): Int {
        val stride = Gray4Canvas.packedStride(PongPlugin.COURT_W)
        val x = PongGame.PADDLE_X + 1
        return (1 until PongPlugin.COURT_H - 1).first { y ->
            val b = packed[y * stride + x / 2].toInt()
            (if (x % 2 == 0) b shr 4 else b) and 0x0F == Gray4Canvas.MAX_LEVEL
        }
    }
}
