package net.prototux.nothingeven.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import net.prototux.nothingeven.ui.graph.AppGraph
import net.prototux.nothingeven.ui.shell.AppShell
import net.prototux.nothingeven.ui.shell.Navigator
import net.prototux.nothingeven.ui.shell.ScreenModels
import net.prototux.nothingeven.ui.theme.AppTheme

/**
 * The whole app UI, shared by Android and desktop. The theme follows the settings; nothing else does. Pass a
 * [navigator] held by the platform to drive navigation from outside (Android's system back: call
 * [Navigator.back] and leave the app when it returns false).
 */
@Composable
fun NothingEvenApp(graph: AppGraph, navigator: Navigator = remember { Navigator() }) {
    val scope = rememberCoroutineScope()
    val models = remember(graph) { ScreenModels(graph, scope) }
    val settings by graph.settings.settings.collectAsState()
    AppTheme(settings.theme, settings.darkMode, settings.dynamicColor) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            AppShell(models, navigator)
        }
    }
}
