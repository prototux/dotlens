package net.prototux.nothingeven.ui.theme

/** One lit dot of a [DotLayout], counted from the top-left. */
internal data class Dot(val column: Int, val row: Int)

/** A line of dot-matrix glyphs: its size in dots and the lit ones. */
internal data class DotLayout(val columns: Int, val rows: Int, val lit: List<Dot>)

/**
 * A 7-row dot-matrix face for figures: digits and the few signs that battery, clock, heart rate, steps and
 * temperature need. Our own drawing, not taken from any font. Glyphs are as wide as they need ('1' is 5 dots,
 * ':' is 1), with one blank column between them.
 */
internal object DotFont {
    const val ROWS = 7
    private const val GAP = 1

    val glyphs: Map<Char, List<String>> = mapOf(
        '0' to listOf(".###.", "#...#", "#..##", "#.#.#", "##..#", "#...#", ".###."),
        '1' to listOf("..#..", ".##..", "..#..", "..#..", "..#..", "..#..", ".###."),
        '2' to listOf(".###.", "#...#", "....#", "...#.", "..#..", ".#...", "#####"),
        '3' to listOf("#####", "...#.", "..#..", "...#.", "....#", "#...#", ".###."),
        '4' to listOf("...#.", "..##.", ".#.#.", "#..#.", "#####", "...#.", "...#."),
        '5' to listOf("#####", "#....", "####.", "....#", "....#", "#...#", ".###."),
        '6' to listOf("..##.", ".#...", "#....", "####.", "#...#", "#...#", ".###."),
        '7' to listOf("#####", "....#", "...#.", "..#..", ".#...", ".#...", ".#..."),
        '8' to listOf(".###.", "#...#", "#...#", ".###.", "#...#", "#...#", ".###."),
        '9' to listOf(".###.", "#...#", "#...#", ".####", "....#", "...#.", ".##.."),
        ':' to listOf(".", ".", "#", ".", "#", ".", "."),
        '.' to listOf(".", ".", ".", ".", ".", ".", "#"),
        '%' to listOf("##...", "##..#", "...#.", "..#..", ".#...", "#..##", "...##"),
        '-' to listOf("...", "...", "...", "###", "...", "...", "..."),
        '/' to listOf("....#", "...#.", "...#.", "..#..", ".#...", ".#...", "#...."),
        '°' to listOf(".#.", "#.#", ".#.", "...", "...", "...", "..."),
        ' ' to listOf("..", "..", "..", "..", "..", "..", ".."),
    )

    fun supports(text: String): Boolean = text.isNotEmpty() && text.all { it in glyphs }

    /** Lays out [text]; every character must be [supports]ed. */
    fun layout(text: String): DotLayout {
        require(text.all { it in glyphs }) { "No dot-matrix glyph for: ${text.filterNot { it in glyphs }}" }
        val lit = mutableListOf<Dot>()
        var x = 0
        text.forEachIndexed { i, c ->
            val glyph = glyphs.getValue(c)
            glyph.forEachIndexed { row, line ->
                line.forEachIndexed { col, cell -> if (cell == '#') lit += Dot(x + col, row) }
            }
            x += glyph.first().length + if (i < text.lastIndex) GAP else 0
        }
        return DotLayout(columns = x, rows = ROWS, lit = lit)
    }
}
