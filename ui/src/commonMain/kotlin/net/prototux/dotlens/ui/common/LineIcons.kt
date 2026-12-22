package net.prototux.dotlens.ui.common

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Outline icons for the Material 3 and Even-style themes, in the Material look (24-unit grid, 2-unit round
 * strokes). Our own simple drawings, not Google's artwork: `material-icons-core` is not on :ui's classpath
 * (compose.material3 1.9 no longer brings it). The Nothing theme draws [Glyph]'s dot matrix instead.
 */
object LineIcons {
    /** The check mark of a selected chip. */
    val Check: ImageVector by lazy { icon("Check", "M5 12.5l4.5 4.5L19 7.5") }

    private val byGlyph: Map<Glyph, ImageVector> by lazy { Glyph.entries.associateWith { icon(it.name, path(it)) } }

    fun of(glyph: Glyph): ImageVector = byGlyph.getValue(glyph)

    /** The SVG path of each glyph; `h.01` with a round cap draws a dot. */
    internal fun path(glyph: Glyph): String = when (glyph) {
        Glyph.Home -> "M4 11L12 4L20 11M6 9.5V20H18V9.5M10 20V14H14V20"
        Glyph.Apps -> "M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h6v6h-6z"
        Glyph.Glasses -> "M3 12a4 4 0 1 0 8 0a4 4 0 1 0 -8 0M13 12a4 4 0 1 0 8 0a4 4 0 1 0 -8 0M11 12h2"
        Glyph.Settings ->
            "M12 9a3 3 0 1 0 0 6a3 3 0 1 0 0 -6M12 3v3M12 18v3M3 12h3M18 12h3M5.6 5.6l2.1 2.1M16.3 16.3l2.1 2.1" +
                "M5.6 18.4l2.1 -2.1M16.3 7.7l2.1 -2.1"
        Glyph.Ring -> "M12 5a7 7 0 1 0 0 14a7 7 0 1 0 0 -14M12 8a4 4 0 1 0 0 8a4 4 0 1 0 0 -8"
        Glyph.EvenAi -> "M12 3L13.8 10.2L21 12L13.8 13.8L12 21L10.2 13.8L3 12L10.2 10.2Z"
        Glyph.Conversate -> "M4 5h16v11H9l-5 4z"
        Glyph.Translate -> "M4 6h9M8.5 4v2M6 6c1 4 4 7 7 8M11 6c-1 4 -4 7 -7 8M13 20l4 -9l4 9M14.5 17h5"
        Glyph.Brief -> "M5 4h14v16H5zM8 8h8M8 12h8M8 16h4"
        Glyph.Transcribe -> "M4 6h16M4 10h16M4 14h10M4 18h7"
        Glyph.Teleprompt -> "M3 5h18v12H3zM12 14V8M9 11l3 -3l3 3M8 21h8"
        Glyph.Navigate -> "M12 3L19 20L12 16L5 20Z"
        Glyph.QuickList -> "M4 6l1.5 1.5L8 5M11 6h9M4 12l1.5 1.5L8 11M11 12h9M4 18l1.5 1.5L8 17M11 18h9"
        Glyph.Notes -> "M6 3h9l4 4v14H6zM15 3v4h4M9 12h7M9 16h7"
        Glyph.Terminal -> "M3 5h18v14H3zM7 9l3 3l-3 3M12 15h5"
        Glyph.Dashboard -> "M4 4h7v9H4zM13 4h7v5h-7zM13 11h7v9h-7zM4 15h7v5H4z"
        Glyph.Notifications -> "M6 17V11a6 6 0 0 1 12 0v6l2 2H4zM10 21h4"
        Glyph.Health -> "M12 20C5 15 3 12 3 8.5A4.5 4.5 0 0 1 12 6A4.5 4.5 0 0 1 21 8.5C21 12 19 15 12 20Z"
        Glyph.Providers -> "M4 4h16v6H4zM4 14h16v6H4zM8 7h.01M8 17h.01"
        Glyph.Console -> "M8 7l-5 5l5 5M16 7l5 5l-5 5M14 4l-4 16"
        Glyph.Back -> "M15 5l-7 7l7 7"
        Glyph.Forward -> "M9 5l7 7l-7 7"
        Glyph.Cloud -> "M7 18h10a4 4 0 0 0 0 -8a6 6 0 0 0 -11.5 1.5A3.5 3.5 0 0 0 7 18z"
        Glyph.Firmware -> "M12 3v10M8 9l4 4l4 -4M4 17v3h16v-3"
    }

    private fun icon(name: String, d: String): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
            pathData = addPathNodes(d),
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ).build()
}
