package net.prototux.nothingeven.ui.apps

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import net.prototux.nothingeven.ui.common.BrowserUi
import net.prototux.nothingeven.ui.common.SectionCard
import net.prototux.nothingeven.ui.common.SupportingText
import net.prototux.nothingeven.ui.graph.CaptionLine
import kotlin.time.Instant

/** A searchable list of past items; a tap opens one. */
@Composable
fun <S> HistoryList(
    title: String,
    ui: BrowserUi<S, *>,
    onSearch: (String) -> Unit,
    itemTitle: (S) -> String,
    itemDetail: (S) -> String,
    onOpen: (S) -> Unit,
) {
    SectionCard(title) {
        OutlinedTextField(ui.query, onSearch, Modifier.fillMaxWidth(), label = { Text("Search") }, singleLine = true)
        ui.error?.let { SupportingText(it, MaterialTheme.colorScheme.error) }
        if (ui.items.isEmpty() && ui.error == null) SupportingText(if (ui.query.isBlank()) "Nothing yet." else "No match.")
        ui.items.forEach { item ->
            Column(Modifier.fillMaxWidth().clickable { onOpen(item) }.padding(vertical = 4.dp)) {
                Text(itemTitle(item), style = MaterialTheme.typography.bodyLarge)
                SupportingText(itemDetail(item))
            }
        }
    }
}

@Composable
fun TranscriptLines(lines: List<CaptionLine>) {
    if (lines.isEmpty()) SupportingText("No transcript.")
    val start = lines.firstOrNull()?.at
    lines.forEach { line ->
        val who = line.speaker?.let { "$it: " }.orEmpty()
        Text("[${elapsed(start, line.at)}] $who${line.text}", style = MaterialTheme.typography.bodyMedium)
    }
}

/** `mm:ss` (or `h:mm:ss`) since [start]. */
fun elapsed(start: Instant?, at: Instant): String {
    val s = if (start == null) 0 else (at - start).inWholeSeconds.coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    fun two(n: Long) = n.toString().padStart(2, '0')
    return if (h > 0) "$h:${two(m)}:${two(sec)}" else "${two(m)}:${two(sec)}"
}

/** "12 min", "< 1 min". */
fun minutesLabel(seconds: Int): String = if (seconds < 60) "< 1 min" else "${seconds / 60} min"
