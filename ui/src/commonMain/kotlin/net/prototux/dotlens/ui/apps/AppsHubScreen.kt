package net.prototux.nothingeven.ui.apps

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.common.GlyphIcon
import net.prototux.nothingeven.ui.common.ScreenColumn
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.shell.LocalDetailRoute
import net.prototux.nothingeven.ui.shell.Route
import net.prototux.nothingeven.ui.shell.RouteLink
import net.prototux.nothingeven.ui.theme.LocalThemeSpec

/** The Apps tab: every glasses app as a tile that opens its own screen. */
@Composable
fun AppsHubScreen(model: AppsHubModel, onOpen: (Route) -> Unit) {
    val tiles by model.tiles.collectAsState()
    ScreenColumn("Apps") {
        SupportingText("The apps on your glasses. Each one's servers are set up on the Providers screen.")
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = (maxWidth / MIN_TILE_WIDTH).toInt().coerceIn(2, 4)
            val gap = LocalThemeSpec.current.tokens.cardGap
            Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                tiles.chunked(columns).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                        row.forEach { AppTileCard(it, Modifier.weight(1f), onOpen) }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        // Plugins have no feature switch of their own, so they are one link rather than tiles.
        SectionCard { RouteLink(Route.Plugins, "Extra glasses apps in this version, started from here or the glasses menu", onOpen) }
    }
}

@Composable
private fun AppTileCard(tile: AppTile, modifier: Modifier, onOpen: (Route) -> Unit) {
    val tokens = LocalThemeSpec.current.tokens
    val colors = MaterialTheme.colorScheme
    val selected = LocalDetailRoute.current == tile.route
    val container = when {
        tile.running -> tokens.ongoing
        selected -> colors.secondaryContainer
        else -> colors.surfaceContainer
    }
    val content = when {
        tile.running -> tokens.onOngoing
        selected -> colors.onSecondaryContainer
        tile.enabled -> colors.onSurface
        else -> colors.onSurfaceVariant
    }
    Card(
        onClick = { onOpen(tile.route) },
        modifier = modifier.heightIn(min = TILE_HEIGHT).semantics { stateDescription = tile.status },
        colors = CardDefaults.cardColors(containerColor = container, contentColor = content),
        border = if (tile.enabled) null else BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Column(Modifier.padding(tokens.cardInset), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            GlyphIcon(tile.route.glyph, null, size = 28.dp, color = content)
            Text(tile.route.title, style = MaterialTheme.typography.titleMedium, color = content)
            Text(tile.status, style = MaterialTheme.typography.bodySmall, color = content, maxLines = 2)
        }
    }
}

private val MIN_TILE_WIDTH = 160.dp
private val TILE_HEIGHT = 120.dp
