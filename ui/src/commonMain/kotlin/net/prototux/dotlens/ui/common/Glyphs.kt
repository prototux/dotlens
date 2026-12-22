package net.prototux.dotlens.ui.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import net.prototux.dotlens.ui.model.ThemeId
import net.prototux.dotlens.ui.theme.LocalThemeSpec

/**
 * The app's icons: 7x7 dot-matrix glyphs, our own drawings (no icon dependency, no Even or Nothing artwork).
 * `#` is a lit dot. Only the Nothing theme draws them; the other themes show the same icon as an outline
 * ([LineIcons]).
 */
enum class Glyph(vararg val rows: String) {
    Home("...#...", "..###..", ".#####.", "#######", ".#...#.", ".#.#.#.", ".#.#.#."),
    Apps("##...##", "##...##", ".......", ".......", ".......", "##...##", "##...##"),
    Glasses(".......", ".......", "###.###", "#.###.#", "###.###", ".......", "......."),
    Settings(".#.#.#.", "..###..", "##...##", ".#...#.", "##...##", "..###..", ".#.#.#."),
    Ring("..###..", ".#...#.", "#.....#", "#.....#", "#.....#", ".#...#.", "..###.."),
    EvenAi("...#...", "...#...", "..###..", "#######", "..###..", "...#...", "...#..."),
    Conversate("#######", "#.....#", "#.#.#.#", "#.....#", "#######", ".##....", ".#....."),
    Brief("#######", "#.....#", "#.###.#", "#.....#", "#.##..#", "#.....#", "#######"),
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
    Firmware("...#...", "...#...", ".#.#.#.", "..###..", "...#...", ".......", "#######"),
    ;

    /** Lit cells as (column, row). */
    val dots: List<Pair<Int, Int>> get() = rows.flatMapIndexed { y, row -> row.mapIndexedNotNull { x, c -> if (c == '#') x to y else null } }

    companion object {
        const val GRID = 7
    }
}

/**
 * Draws [glyph] in [color] (the surrounding content colour by default): the dot matrix on the Nothing theme, the
 * matching outline icon ([LineIcons]) on Material 3 and Even-style. With a null [contentDescription] it is
 * decorative and hidden from screen readers, so put the label in the text next to it.
 */
@Composable
fun GlyphIcon(glyph: Glyph, contentDescription: String?, modifier: Modifier = Modifier, size: Dp = 24.dp, color: Color = LocalContentColor.current) {
    if (LocalThemeSpec.current.id != ThemeId.Nothing) {
        Icon(LineIcons.of(glyph), contentDescription, modifier.size(size), tint = color)
        return
    }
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
        glyph.dots.forEach { (x, y) -> drawCircle(color, radius = cell * DOT_RADIUS, center = Offset((x + 0.5f) * cell, (y + 0.5f) * cell)) }
    }
}

private const val DOT_RADIUS = 0.4f
