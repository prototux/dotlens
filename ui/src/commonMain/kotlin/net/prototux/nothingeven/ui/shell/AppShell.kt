package net.prototux.nothingeven.ui.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.common.GlyphIcon
import net.prototux.nothingeven.ui.onboarding.FirstRunScreen
import net.prototux.nothingeven.ui.theme.Themed
import net.prototux.nothingeven.ui.theme.backdrop

/** Phones: a bottom bar. From [RAIL_WIDTH] a navigation rail; from [TWO_PANE_WIDTH] the tab's hub stays on the left. */
private val RAIL_WIDTH = 600.dp
private val TWO_PANE_WIDTH = 1000.dp
private val HUB_PANE = 400.dp

/**
 * The app frame: the first-run flow while it is active, else the four tabs with their screens. Escape goes back
 * (desktop); Android's system back calls [Navigator.back] from the activity. While the first run shows, both go
 * to its steps, not to the tabs behind it.
 */
@Composable
fun AppShell(models: ScreenModels, navigator: Navigator) {
    val nav by navigator.state.collectAsState()
    val firstRun by models.firstRun.state.collectAsState()
    // The backdrop runs under the system bars; the content stays clear of them, of a display cutout and of the
    // keyboard (Android draws edge to edge; on the desktop these insets are zero).
    val frame = Modifier.fillMaxSize().backdrop(Themed.tokens.backdrop).safeDrawingPadding()
        .onPreviewKeyEvent { it.type == KeyEventType.KeyUp && it.key == Key.Escape && navigator.back() }
    CompositionLocalProvider(LocalNavigator provides navigator) {
        if (firstRun.active) {
            DisposableEffect(navigator) {
                navigator.interceptBack(models.firstRun::back)
                onDispose { navigator.interceptBack(null) }
            }
            Box(frame) { FirstRunScreen(models.firstRun, models.devices, navigator::open, models.background) }
            return@CompositionLocalProvider
        }
        BoxWithConstraints(frame) {
            when {
                maxWidth < RAIL_WIDTH -> PhoneFrame(nav, models, navigator)
                else -> RailFrame(nav, models, navigator, twoPane = maxWidth >= TWO_PANE_WIDTH)
            }
        }
    }
}

@Composable
private fun PhoneFrame(nav: NavState, models: ScreenModels, navigator: Navigator) {
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) { Page(nav.route, backLabel(nav), models, navigator) }
        BottomBar(nav.tab, navigator::select)
    }
}

@Composable
private fun RailFrame(nav: NavState, models: ScreenModels, navigator: Navigator, twoPane: Boolean) {
    Row(Modifier.fillMaxSize()) {
        Rail(nav.tab, navigator::select)
        VerticalDivider()
        if (twoPane && nav.tab != Tab.Home) {
            val detail = nav.route.takeUnless { it.isRoot }
            CompositionLocalProvider(LocalDetailRoute provides detail) {
                Box(Modifier.width(HUB_PANE).fillMaxHeight()) { RouteContent(nav.tab.root, models, navigator::open) }
            }
            VerticalDivider()
            Box(Modifier.weight(1f).fillMaxHeight()) {
                if (detail == null) DetailPlaceholder(nav.tab) else Page(detail, backLabel(nav), models, navigator)
            }
        } else {
            Box(Modifier.weight(1f).fillMaxHeight()) { Page(nav.route, backLabel(nav), models, navigator) }
        }
    }
}

/** A tab's root as it is; any other screen under a back bar naming where back goes. */
@Composable
private fun Page(route: Route, back: String, models: ScreenModels, navigator: Navigator) {
    if (route.isRoot) {
        RouteContent(route, models, navigator::open)
        return
    }
    Column(Modifier.fillMaxSize()) {
        BackBar(back, navigator::back)
        Box(Modifier.weight(1f).fillMaxWidth()) { RouteContent(route, models, navigator::open) }
    }
}

/** Where back leads from [s]: the screen below, the tab another tab's link came from, or the tab's hub. */
internal fun backLabel(s: NavState): String = when {
    s.stack.size > 1 -> s.stack[s.stack.size - 2].title
    s.returnTo != null -> s.returnTo.root.title
    else -> s.tab.root.title
}

@Composable
private fun BottomBar(current: Tab, onPick: (Tab) -> Unit) {
    val style = Themed.components.navBar
    Column {
        style.divider?.let { HorizontalDivider(color = it) }
        NavigationBar(containerColor = style.container) {
            Tab.entries.forEach { tab ->
                NavigationBarItem(
                    selected = tab == current,
                    onClick = { onPick(tab) },
                    icon = { GlyphIcon(tab.glyph, null) },
                    label = { TabLabel(tab, tab == current) },
                    colors = Themed.navigationBarItemColors(),
                )
            }
        }
    }
}

@Composable
private fun Rail(current: Tab, onPick: (Tab) -> Unit) {
    val style = Themed.components.navBar
    NavigationRail(containerColor = style.container) {
        Tab.entries.forEach { tab ->
            NavigationRailItem(
                selected = tab == current,
                onClick = { onPick(tab) },
                icon = { GlyphIcon(tab.glyph, null) },
                label = { TabLabel(tab, tab == current) },
                colors = NavigationRailItemDefaults.colors(
                    selectedIconColor = style.selectedIcon,
                    selectedTextColor = style.selectedLabel,
                    indicatorColor = style.indicator,
                    unselectedIconColor = style.unselected,
                    unselectedTextColor = style.unselected,
                ),
            )
        }
    }
}

/**
 * The tab's label; under the selected one, the theme's marker dot when it has one (Nothing's red, see
 * [net.prototux.nothingeven.ui.theme.NavBarStyle.marker]). Drawn outside the label's bounds so the bar's layout
 * is the same in every theme; decorative only.
 */
@Composable
private fun TabLabel(tab: Tab, selected: Boolean) {
    val marker = Themed.components.navBar.marker.takeIf { selected }
    Text(
        tab.label,
        Modifier.drawWithContent {
            drawContent()
            if (marker != null) drawCircle(marker, radius = MARKER_RADIUS.toPx(), center = Offset(size.width / 2, size.height + MARKER_GAP.toPx()))
        },
    )
}

private val MARKER_RADIUS = 2.dp
private val MARKER_GAP = 4.dp
