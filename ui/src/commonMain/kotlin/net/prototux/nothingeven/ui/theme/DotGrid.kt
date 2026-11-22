package net.prototux.nothingeven.ui.theme

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap

/**
 * Draws the theme's [backdrop] behind the content: nothing for [Backdrop.Plain], the dot grid for
 * [Backdrop.DotGrid]. A modifier, not a wrapper, so a theme switch never moves the content in the
 * composition tree (its state, such as the open screen, survives the switch).
 */
fun Modifier.backdrop(backdrop: Backdrop): Modifier = when (backdrop) {
    Backdrop.Plain -> this
    is Backdrop.DotGrid -> drawWithCache {
        val centres = dotGridCentres(size.width, size.height, backdrop.pitch.toPx())
        val dot = backdrop.dot.toPx()
        onDrawBehind { drawPoints(centres, PointMode.Points, backdrop.color, strokeWidth = dot, cap = StrokeCap.Round) }
    }
}

/**
 * Dot centres every [pitch] px over a [width] x [height] px area, the grid centred so that the margins left
 * and right (and top and bottom) are equal.
 */
internal fun dotGridCentres(width: Float, height: Float, pitch: Float): List<Offset> {
    require(pitch > 0f) { "pitch must be positive: $pitch" }
    if (width <= 0f || height <= 0f) return emptyList()
    val columns = (width / pitch).toInt()
    val rows = (height / pitch).toInt()
    val left = (width - columns * pitch) / 2
    val top = (height - rows * pitch) / 2
    return buildList((columns + 1) * (rows + 1)) {
        for (r in 0..rows) for (c in 0..columns) add(Offset(left + c * pitch, top + r * pitch))
    }
}
