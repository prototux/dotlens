package net.prototux.nothingeven.desktop.shell

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter

/**
 * The window and tray icon: a dot-matrix ring on a black disc (readable on light and dark panels), drawn in
 * code so no image is shipped. Connected fills the centre, connecting lights half the ring, off dims it,
 * attention turns it red.
 */
internal class StatusIcon(private val glyph: LinkGlyph) : Painter() {
    override val intrinsicSize = Size(SIZE, SIZE)

    override fun DrawScope.onDraw() {
        val cell = size.minDimension / GRID
        drawCircle(Color.Black, radius = size.minDimension / 2)
        val lit = when (glyph) {
            LinkGlyph.Attention -> RED
            LinkGlyph.Off -> DIM
            else -> WHITE
        }
        RING.forEach { (col, row) ->
            val on = glyph != LinkGlyph.Connecting || row <= GRID / 2
            dot(col, row, cell, if (on) lit else DIM)
        }
        if (glyph == LinkGlyph.Connected || glyph == LinkGlyph.Attention) dot(GRID / 2, GRID / 2, cell, lit)
    }

    private fun DrawScope.dot(col: Int, row: Int, cell: Float, color: Color) =
        drawCircle(color, radius = cell * DOT, center = Offset((col + 0.5f) * cell, (row + 0.5f) * cell))

    override fun equals(other: Any?) = other is StatusIcon && other.glyph == glyph

    override fun hashCode() = glyph.hashCode()

    companion object {
        private const val SIZE = 64f
        private const val GRID = 9
        private const val DOT = 0.36f
        private val WHITE = Color(0xFFF2F2F2)
        private val DIM = Color(0xFF5A5A5A)

        /** The Nothing theme's red (NothingSpec.RED_ON_DARK: the icon's disc is black). */
        private val RED = Color(0xFFFF4D45)

        /** A circle of radius 3 on the 9 x 9 grid, centre (4, 4). */
        private val RING = listOf(
            3 to 1, 4 to 1, 5 to 1,
            2 to 2, 6 to 2,
            1 to 3, 7 to 3,
            1 to 4, 7 to 4,
            1 to 5, 7 to 5,
            2 to 6, 6 to 6,
            3 to 7, 4 to 7, 5 to 7,
        )
    }
}
