package net.prototux.nothingeven.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Unlit dots are drawn faintly, like an LED panel; decorative, so no contrast requirement. */
private const val UNLIT_ALPHA = 0.12f

/** Lit dot diameter as a share of the pitch. */
private const val DOT_FILL = 0.78f

/**
 * A large figure (battery %, clock, heart rate): dot-matrix on themes whose [ThemeTokens.figureStyle] is
 * [FigureStyle.DotMatrix] and the text has only glyphs [DotFont] knows, otherwise text in the figure font.
 * [style] sets the size either way. [contentDescription] defaults to [text]; pass "85 percent" style
 * wording where a screen reader would read the signs badly.
 */
@Composable
fun Figure(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    contentDescription: String = text,
) {
    val tokens = LocalThemeSpec.current.tokens
    val ink = color.takeOrElse { style.color.takeOrElse { LocalContentColor.current } }
    if (tokens.figureStyle == FigureStyle.DotMatrix && DotFont.supports(text)) {
        val fontSize = if (style.fontSize.isSp) style.fontSize else 28.sp
        // About 8 dots per em keeps the dot block near the cap height of text at the same size.
        val pitch = with(LocalDensity.current) { fontSize.toDp() } / 8
        DotMatrixText(text, ink, modifier, pitch = pitch, contentDescription = contentDescription)
    } else {
        val label = contentDescription
        Text(
            text,
            modifier.clearAndSetSemantics { this.contentDescription = label },
            color = ink,
            style = style.copy(fontFamily = tokens.figureFont),
        )
    }
}

/** [text] drawn as dots every [pitch]; every character must be in [DotFont]. */
@Composable
fun DotMatrixText(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    pitch: Dp = 4.dp,
    unlit: Color = color.copy(alpha = UNLIT_ALPHA),
    contentDescription: String = text,
) {
    val layout = remember(text) { DotFont.layout(text) }
    val lit = remember(layout) { layout.lit.toSet() }
    val label = contentDescription
    Canvas(
        modifier.size(pitch * layout.columns, pitch * layout.rows)
            .clearAndSetSemantics { this.contentDescription = label },
    ) {
        val step = pitch.toPx()
        val radius = step * DOT_FILL / 2
        for (row in 0 until layout.rows) for (col in 0 until layout.columns) {
            val on = Dot(col, row) in lit
            if (!on && unlit.alpha == 0f) continue
            drawCircle(if (on) color else unlit, radius, Offset(step * (col + 0.5f), step * (row + 0.5f)))
        }
    }
}
