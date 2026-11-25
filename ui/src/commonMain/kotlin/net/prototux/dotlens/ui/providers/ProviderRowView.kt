package net.prototux.nothingeven.ui.providers

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.common.Glyph
import net.prototux.nothingeven.ui.common.GlyphIcon
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.common.localTime
import net.prototux.nothingeven.ui.theme.LocalThemeSpec
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * One provider kind: status dot, name, status and what uses it, chevron. Tapping opens the form below it in place.
 * [scrollTo] brings the row into view once (a deep link from an app screen), then calls [onScrolled].
 */
@Composable
internal fun ProviderRow(row: ProviderRowUi, saving: Boolean, model: ProvidersModel, scrollTo: Boolean, onScrolled: () -> Unit) {
    val requester = remember { BringIntoViewRequester() }
    if (scrollTo) {
        LaunchedEffect(row.kind) {
            requester.bringIntoView()
            onScrolled()
        }
    }
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(requester)) {
        RowHeader(row) { model.toggle(row.kind) }
        if (row.expanded) {
            Column(Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(LocalThemeSpec.current.tokens.itemGap)) {
                StatusDetail(row.status)
                if (row.form == null) SupportingText(NOT_IN_THIS_VERSION) else ProviderForm(row.form, saving, model)
            }
        }
    }
}

@Composable
private fun RowHeader(row: ProviderRowUi, onClick: () -> Unit) {
    val secondary = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().heightIn(min = LocalThemeSpec.current.tokens.touchTarget).clip(MaterialTheme.shapes.small)
            .clickable(role = Role.Button, onClickLabel = if (row.expanded) "Collapse" else "Expand", onClick = onClick)
            .semantics { stateDescription = if (row.expanded) "Expanded" else "Collapsed" }
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        StatusDot(row.status.health)
        Column(Modifier.weight(1f)) {
            Text(row.label, style = MaterialTheme.typography.bodyLarge)
            // The label carries the status in words: the dot's colour is never the only cue.
            val line = listOfNotNull(row.status.label, row.usedBy).joinToString(" · ")
            Text(line, style = MaterialTheme.typography.bodySmall, color = secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        GlyphIcon(Glyph.Forward, null, Modifier.rotate(if (row.expanded) 270f else 90f), size = 16.dp, color = secondary)
    }
}

/** Decorative (hidden from screen readers): the row's text says the same. */
@Composable
private fun StatusDot(health: ProviderHealth) {
    Box(Modifier.size(12.dp).clip(CircleShape).background(statusColor(health)))
}

/**
 * The dot colours come from the theme: [net.prototux.nothingeven.ui.theme.ThemeTokens.statusOk] for a passed test,
 * the error colour (Nothing: its red accent) for a failed one, the secondary text colour otherwise.
 */
@Composable
private fun statusColor(health: ProviderHealth): Color = when (health) {
    ProviderHealth.Ok -> LocalThemeSpec.current.tokens.statusOk
    ProviderHealth.Failed -> MaterialTheme.colorScheme.error
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
private fun StatusDetail(status: ProviderStatus) {
    val color = if (status.health == ProviderHealth.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    SupportingText(statusText(status, Clock.System.now()), color)
}

/** The expanded row's first line: which neutral state it is, or when the last test passed or failed and why. */
internal fun statusText(status: ProviderStatus, now: Instant): String {
    val at = status.at?.let { " at ${localTime(it, now)}" }.orEmpty()
    return when (status.health) {
        ProviderHealth.Ok -> "Connection test passed$at" + (status.detail?.let { ": $it" } ?: ".")
        ProviderHealth.Failed -> "Connection test failed$at: ${status.detail ?: "no reason given"}"
        ProviderHealth.Testing -> "Testing the connection…"
        else -> status.detail ?: status.label
    }
}
