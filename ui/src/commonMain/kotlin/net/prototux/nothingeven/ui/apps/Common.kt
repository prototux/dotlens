package net.prototux.nothingeven.ui.apps

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import net.prototux.nothingeven.ui.common.SupportingText

/** The line every app section shows while its feature is off in Settings > Features. */
@Composable
fun FeatureOffNote(app: String, enabled: Boolean) {
    if (!enabled) SupportingText("$app is turned off in Settings > Features; the glasses cannot start it.", MaterialTheme.colorScheme.error)
}
