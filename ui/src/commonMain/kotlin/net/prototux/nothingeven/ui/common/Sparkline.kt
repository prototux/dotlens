package net.prototux.nothingeven.ui.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/**
 * One series as a 2 dp line in the theme's primary colour, scaled to its own range, with a faint baseline.
 * The values are always also given as text next to it, so the line is never the only carrier of the number.
 * Fewer than two points draw only the baseline.
 */
@Composable
fun Sparkline(points: List<Float>, modifier: Modifier = Modifier) {
    val line = MaterialTheme.colorScheme.primary
    val base = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier.fillMaxWidth().height(48.dp)) {
        val stroke = 2.dp.toPx()
        drawLine(base, Offset(0f, size.height - stroke / 2), Offset(size.width, size.height - stroke / 2), strokeWidth = 1.dp.toPx())
        if (points.size < 2) return@Canvas
        val low = points.min()
        val span = (points.max() - low).takeIf { it > 0f } ?: 1f
        val stepX = size.width / (points.size - 1)
        val usable = size.height - stroke
        val path = Path()
        points.forEachIndexed { i, v ->
            val x = i * stepX
            val y = stroke / 2 + usable * (1f - (v - low) / span)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, line, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
