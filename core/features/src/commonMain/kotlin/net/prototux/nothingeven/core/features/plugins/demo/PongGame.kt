package net.prototux.nothingeven.core.features.plugins.demo

import net.prototux.nothingeven.core.device.surface.Gray4Canvas

/**
 * A one-player pong on a small court: a paddle on the left wall, a ball that bounces off the other three. Each
 * return scores a point; a miss resets the score and serves again. Pure state, stepped by [tick]: the plugin owns
 * timing and drawing. Positions are in pixels.
 */
class PongGame(val width: Int, val height: Int) {
    init {
        require(width >= MIN_SIZE && height >= MIN_SIZE) { "court ${width}x$height is too small" }
    }

    var paddleY: Int = (height - PADDLE_H) / 2
        private set
    var ballX: Int = 0
        private set
    var ballY: Int = 0
        private set
    private var vx = -SPEED_X
    private var vy = SPEED_Y

    var score: Int = 0
        private set
    var best: Int = 0
    var paused: Boolean = false
        private set
    var misses: Int = 0
        private set

    init {
        serve()
    }

    /** Moves the paddle one step up (negative) or down (positive), kept on the court. */
    fun move(steps: Int) {
        paddleY = (paddleY + steps * PADDLE_STEP).coerceIn(0, height - PADDLE_H)
    }

    fun togglePause() {
        paused = !paused
    }

    /** One step of the ball; nothing moves while paused. */
    fun tick() {
        if (paused) return
        ballX += vx
        ballY += vy
        if (ballY <= 0 || ballY >= height - BALL) {
            ballY = ballY.coerceIn(0, height - BALL)
            vy = -vy
        }
        if (ballX >= width - BALL) {
            ballX = width - BALL
            vx = -vx
        }
        if (ballX <= PADDLE_X + PADDLE_W) {
            val hit = ballY + BALL > paddleY && ballY < paddleY + PADDLE_H
            if (hit) {
                ballX = PADDLE_X + PADDLE_W + 1
                vx = -vx
                score++
                best = maxOf(best, score)
            } else {
                score = 0
                misses++
                serve()
            }
        }
    }

    fun draw(c: Gray4Canvas) {
        require(c.width == width && c.height == height) { "canvas ${c.width}x${c.height} for a ${width}x$height court" }
        c.clear()
        c.strokeRect(0, 0, width, height, BORDER)
        for (y in 2 until height step 4) c.fillRect(width / 2, y, 1, 2, NET)
        c.fillRect(PADDLE_X, paddleY, PADDLE_W, PADDLE_H, Gray4Canvas.MAX_LEVEL)
        c.fillRect(ballX, ballY, BALL, BALL, Gray4Canvas.MAX_LEVEL)
    }

    private fun serve() {
        ballX = width / 2
        ballY = height / 2
        vx = -SPEED_X
        vy = if (misses % 2 == 0) SPEED_Y else -SPEED_Y
    }

    companion object {
        const val PADDLE_X = 2
        const val PADDLE_W = 3
        const val PADDLE_H = 16
        const val PADDLE_STEP = 6
        const val BALL = 4
        const val SPEED_X = 3
        const val SPEED_Y = 2
        private const val MIN_SIZE = 32
        private const val BORDER = 6
        private const val NET = 3
    }
}
