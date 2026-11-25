package net.prototux.nothingeven.core.features.plugins.demo

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.prototux.nothingeven.core.device.Container
import net.prototux.nothingeven.core.device.ContainerSurface
import net.prototux.nothingeven.core.device.ForwardedInput
import net.prototux.nothingeven.core.device.GestureKind
import net.prototux.nothingeven.core.device.Lens
import net.prototux.nothingeven.core.device.Rect
import net.prototux.nothingeven.core.device.surface.Gray4Canvas
import net.prototux.nothingeven.core.features.plugins.GlassesPlugin
import net.prototux.nothingeven.core.features.plugins.PluginContext
import net.prototux.nothingeven.core.features.plugins.PluginIcon
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/**
 * The demo plugin and input test (PLAN P8 exit): a pong court redrawn on every game tick, so the frame rate is
 * what the link delivers, with a status line (clock, score, measured fps, battery). Swipe forward or back on the
 * temple (or the ring) to move the paddle, tap to pause, double tap to quit.
 *
 * The court is 128x60 so its 4-bit BMP (3958 B) fits one 4096 B chunk: one ack per frame, about 0.35 s with the
 * link's 10 ms packet gap and the official 176 ms image ack (`G2_BLE_PROTOCOL.md` §9). A full 288x144 image is six
 * chunks, about 2 s a frame.
 */
class PongPlugin(private val tick: Duration = TICK) : GlassesPlugin {
    override val id = "pong"
    override val name = "Pong input test"
    override val icon = PluginIcon.EvenHub

    override val page: List<Container> = listOf(
        Container.Text(STATUS, "status", Rect(0, 0, 576, 48), "Pong", captureEvents = true),
        Container.Image(COURT, "court", Rect((576 - COURT_W) / 2, 64, COURT_W, COURT_H)),
        Container.Text(HELP, "help", Rect(0, 240, 576, 48), HELP_TEXT),
    )

    private enum class Action { Up, Down, Pause, Quit }

    override suspend fun run(surface: ContainerSurface, context: PluginContext): Unit = coroutineScope {
        val game = PongGame(COURT_W, COURT_H).apply { best = context.storage.get(BEST)?.toIntOrNull() ?: 0 }
        val actions = Channel<Action>(Channel.UNLIMITED)
        val reader = launch {
            context.input.collect { e -> actionOf(e)?.let { actions.send(it) } }
            actions.send(Action.Quit)
        }
        val canvas = Gray4Canvas(COURT_W, COURT_H)
        var status = ""
        var shown = ByteArray(0)
        var fps = fpsText(0.0)
        var ticks = 0L
        play@ while (true) {
            while (true) {
                when (actions.tryReceive().getOrNull() ?: break) {
                    Action.Up -> game.move(-1)
                    Action.Down -> game.move(1)
                    Action.Pause -> game.togglePause()
                    Action.Quit -> break@play
                }
            }
            game.tick()
            game.draw(canvas)
            // Paused, nothing moves: no frame to send.
            val pixels = canvas.packed()
            if (!pixels.contentEquals(shown)) {
                shown = pixels
                context.frames.image(COURT, pixels)
            }
            // The fps figure changes once a second, so the status line is not re-sent on every frame.
            if (ticks++ % FPS_REFRESH_TICKS == 0L) fps = fpsText(context.frames.stats.value.fps)
            val line = statusLine(game, context, fps)
            if (line != status) {
                status = line
                context.frames.text(STATUS, line)
            }
            delay(tick)
        }
        reader.cancel()
        if (game.best > 0) context.storage.put(BEST, game.best.toString())
        context.log("pong: quit, best ${game.best}")
    }

    /** Swipes arrive as text events on the capturing container or as system events (`G2_BLE_PROTOCOL.md` §6.6). */
    private fun actionOf(e: ForwardedInput): Action? = when (e) {
        ForwardedInput.ScrollTop -> Action.Up
        ForwardedInput.ScrollBottom -> Action.Down
        ForwardedInput.Click -> Action.Pause
        ForwardedInput.DoubleClick, ForwardedInput.SystemExit -> Action.Quit
        is ForwardedInput.TextEvent -> when (e.gesture) {
            GestureKind.ScrollTop -> Action.Up
            GestureKind.ScrollBottom -> Action.Down
            GestureKind.Click -> Action.Pause
            GestureKind.DoubleClick -> Action.Quit
        }
        else -> null
    }

    /** Changes about once a second (the clock) and whenever the score does. */
    private fun statusLine(game: PongGame, context: PluginContext, fps: String): String {
        val now = context.clock.now()
        val battery = context.status.value.battery.let { it[Lens.Right] ?: it.values.firstOrNull() }
        return listOfNotNull(
            clockText(now, context.utcOffset(now)),
            if (game.paused) "paused" else "score ${game.score}",
            "best ${game.best}",
            fps,
            battery?.let { "battery $it %" },
        ).joinToString("   ")
    }

    companion object {
        const val STATUS = 1
        const val COURT = 2
        const val HELP = 3
        const val COURT_W = 128
        const val COURT_H = 60
        const val BEST = "best"
        const val HELP_TEXT = "Swipe to move   Tap to pause   Double tap to quit"

        /** 10 game steps a second; the frame rate is what the link allows on top of that. */
        val TICK: Duration = 100.milliseconds
        private const val FPS_REFRESH_TICKS = 10L

        fun fpsText(fps: Double): String {
            val tenths = (fps * 10).roundToInt()
            return "${tenths / 10}.${tenths % 10} fps"
        }

        /** `14:05:09` in local time. */
        fun clockText(now: Instant, offset: Duration): String {
            val secs = (now.epochSeconds + offset.inWholeSeconds).mod(SECONDS_PER_DAY)
            fun two(v: Long) = v.toString().padStart(2, '0')
            return "${two(secs / 3600)}:${two(secs % 3600 / 60)}:${two(secs % 60)}"
        }

        private const val SECONDS_PER_DAY = 86_400L
    }
}
