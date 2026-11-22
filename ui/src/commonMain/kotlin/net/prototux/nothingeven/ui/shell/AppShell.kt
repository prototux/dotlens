package net.prototux.nothingeven.ui.shell

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.apps.AppsScreen
import net.prototux.nothingeven.ui.console.ConsoleScreen
import net.prototux.nothingeven.ui.dashboard.DashboardScreen
import net.prototux.nothingeven.ui.devices.DevicesScreen
import net.prototux.nothingeven.ui.evenai.EvenAiScreen
import net.prototux.nothingeven.ui.glasses.GlassesSettingsScreen
import net.prototux.nothingeven.ui.health.HealthScreen
import net.prototux.nothingeven.ui.home.HomeScreen
import net.prototux.nothingeven.ui.notifications.NotificationsScreen
import net.prototux.nothingeven.ui.providers.ProvidersScreen
import net.prototux.nothingeven.ui.settings.SettingsScreen

/** Below this width the navigation is a tab row on top, above it a side list (desktop, tablets). */
private val WIDE_LAYOUT = 720.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppShell(models: ScreenModels) {
    var screen by remember { mutableStateOf(Screen.Home) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth >= WIDE_LAYOUT) {
            Row(Modifier.fillMaxSize()) {
                SideNav(screen) { screen = it }
                Content(screen, models) { screen = it }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                PrimaryScrollableTabRow(selectedTabIndex = screen.ordinal, edgePadding = 8.dp) {
                    Screen.entries.forEach { s ->
                        Tab(selected = s == screen, onClick = { screen = s }, text = { Text(s.title) })
                    }
                }
                Content(screen, models) { screen = it }
            }
        }
    }
}

@Composable
private fun SideNav(current: Screen, onPick: (Screen) -> Unit) {
    Surface(Modifier.width(220.dp).fillMaxHeight(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(12.dp)) {
            Text("NothingEven", Modifier.padding(12.dp), style = MaterialTheme.typography.titleLarge)
            Screen.entries.forEach { s ->
                NavigationDrawerItem(label = { Text(s.title) }, selected = s == current, onClick = { onPick(s) })
            }
        }
    }
}

@Composable
private fun Content(screen: Screen, models: ScreenModels, navigate: (Screen) -> Unit) {
    when (screen) {
        Screen.Home -> HomeScreen(models.home) { navigate(Screen.Devices) }
        Screen.Devices -> DevicesScreen(models.devices)
        Screen.Glasses -> GlassesSettingsScreen(models.glasses)
        Screen.Health -> HealthScreen(models.health)
        Screen.EvenAi -> EvenAiScreen(models.evenAi)
        Screen.Apps -> AppsScreen(models.apps)
        Screen.Dashboard -> DashboardScreen(models.dashboard)
        Screen.Notifications -> NotificationsScreen(models.notifications)
        Screen.Providers -> ProvidersScreen(models.providers)
        Screen.Settings -> SettingsScreen(models.settings)
        Screen.Console -> ConsoleScreen(models.console)
    }
}
