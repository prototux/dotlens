package net.prototux.nothingeven.ui.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.common.Glyph
import net.prototux.nothingeven.ui.common.GlyphIcon
import net.prototux.nothingeven.ui.theme.Themed

/** The way back above a screen that is not a tab's root; [to] names where it leads. 48 dp tall at least. */
@Composable
internal fun BackBar(to: String, onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = (Themed.tokens.screenMargin - 12.dp).coerceAtLeast(0.dp)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onBack, modifier = Modifier.semantics { contentDescription = "Back to $to" }) {
            GlyphIcon(Glyph.Back, null, size = 16.dp)
            Spacer(Modifier.width(8.dp))
            Text(to)
        }
    }
}

/** The right pane of a two-pane window before anything is picked on the left. */
@Composable
internal fun DetailPlaceholder(tab: Tab) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            GlyphIcon(tab.glyph, null, size = 48.dp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                when (tab) {
                    Tab.Apps -> "Pick an app on the left."
                    Tab.Glasses -> "Pick a page on the left, or pair from the list."
                    else -> "Pick a page on the left."
                },
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
