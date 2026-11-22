package net.prototux.nothingeven.ui.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.model.ThemeId
import net.prototux.nothingeven.ui.theme.LocalThemeSpec

/**
 * The app's icons: 7x7 dot-matrix glyphs, our own drawings (no icon dependency, no Even or Nothing artwork).
 * `#` is a lit dot. Drawn as round dots on the Nothing theme and as square pixels on the others.
 */
enum class Glyph(vararg val rows: String) {
    Home("...#...", "..###..", ".#####.", "#######", ".#...#.", ".#.#.#.", ".#.#.#."),
    Apps("##...##", "##...##", ".......", ".......", ".......", "##...##", "##...##"),
    Glasses(".......", ".......", "###.###", "#.###.#", "###.###", ".......", "......."),
    Settings(".#.#.#.", "..###..", "##...##", ".#...#.", "##...##", "..###..", ".#.#.#."),
    Ring("..###..", ".#...#.", "#.....#", "#.....#", "#.....#", ".#...#.", "..###.."),
    EvenAi("...#...", "...#...", "..###..", "#######", "..###..", "...#...", "...#..."),
    Conversate("#######", "#.....#", "#.#.#.#", "#.....#", "#######", ".##....", ".#....."),
    Translate(".....#.", "#######", ".....#.", ".......", ".#.....", "#######", ".#....."),
    Transcribe("#######", ".......", "#####..", ".......", "######.", ".......", "###...."),
    Teleprompt("...#...", "..###..", ".#.#.#.", "...#...", "#######", "#.....#", "#######"),
    Navigate("...#...", "..###..", ".#####.", "#######", "...#...", "...#...", "...#..."),
    QuickList("##.####", "##.....", ".......", "##.####", "##.....", ".......", "##.####"),
    Notes("#####..", "#...##.", "#.....#", "#.###.#", "#.....#", "#.###.#", "#######"),
    Terminal(".......", "#......", ".#.....", "..#....", ".#.....", "#..####", "......."),
    Dashboard("#######", "#..#..#", "#..#..#", "#######", "#.....#", "#.....#", "#######"),
    Notifications("...#...", "..###..", ".#####.", ".#####.", ".#####.", "#######", "...#..."),
    Health(".##.##.", "#######", "#######", ".#####.", "..###..", "...#...", "......."),
    Providers("#######", "#.....#", "#######", ".......", "#######", "#.....#", "#######"),
    Console(".......", "...#...", "...#...", "#.##.##", "....#..", "....#..", "......."),
    Back("....#..", "...#...", "..#....", ".#.....", "..#....", "...#...", "....#.."),
    Forward("..#....", "...#...", "....#..", ".....#.", "....#..", "...#...", "..#...."),
    Cloud(".......", "..##...", ".####..", "######.", "#######", ".......", "......."),
    ;

    /** Lit cells as (column, row). */
    val dots: List<Pair<Int, Int>> get() = rows.flatMapIndexed { y, row -> row.mapIndexedNotNull { x, c -> if (c == '#') x to y else null } }

    companion object {
        const val GRID = 7
    }
}

/**
 * Draws [glyph] in [color] (the surrounding content colour by default). With a null [contentDescription] it is
 * decorative and hidden from screen readers, so put the label in the text next to it.
 */
@Composable
fun GlyphIcon(glyph: Glyph, contentDescription: String?, modifier: Modifier = Modifier, size: Dp = 24.dp, color: Color = LocalContentColor.current) {
    val round = LocalThemeSpec.current.id == ThemeId.Nothing
    val a11y = if (contentDescription == null) {
        Modifier.clearAndSetSemantics {}
    } else {
        Modifier.semantics {
            this.contentDescription = contentDescription
            role = Role.Image
        }
    }
    Canvas(modifier.size(size).then(a11y)) {
        val cell = this.size.minDimension / Glyph.GRID
        glyph.dots.forEach { (x, y) ->
            val center = Offset((x + 0.5f) * cell, (y + 0.5f) * cell)
            if (round) {
                drawCircle(color, radius = cell * DOT_RADIUS, center = center)
            } else {
                val side = cell * PIXEL_SIDE
                drawRoundRect(
                    color,
                    topLeft = Offset(center.x - side / 2, center.y - side / 2),
                    size = Size(side, side),
                    cornerRadius = CornerRadius(side * PIXEL_ROUNDING),
                )
            }
        }
    }
}

private const val DOT_RADIUS = 0.4f
private const val PIXEL_SIDE = 0.86f
private const val PIXEL_ROUNDING = 0.2f
