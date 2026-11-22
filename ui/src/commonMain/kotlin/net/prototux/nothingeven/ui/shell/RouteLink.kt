package net.prototux.nothingeven.ui.shell

import androidx.compose.runtime.Composable
import net.prototux.nothingeven.ui.common.LinkRow

/** A [LinkRow] to [route]; selected while the two-pane window shows it on the right. */
@Composable
fun RouteLink(route: Route, supporting: String?, onOpen: (Route) -> Unit) {
    val shown = LocalDetailRoute.current
    LinkRow(route.title, supporting, route.glyph, { onOpen(route) }, selected = shown == route)
}
