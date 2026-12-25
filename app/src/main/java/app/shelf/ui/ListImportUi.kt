package app.shelf.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.shelf.data.ParsedList
import app.shelf.importer.ImportMode
import app.shelf.importer.ImportReport

/** ⋮ on Want to Read: import a list, share it as text, or save a backup file. */
@Composable
fun ListMenu(importing: Boolean, hasBooks: Boolean, onImport: () -> Unit, onShareText: () -> Unit, onSaveBackup: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "More") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(if (importing) "Import in Progress" else "Import List…") },
                enabled = !importing,
                onClick = { open = false; onImport() },
            )
            DropdownMenuItem(text = { Text("Share as Text") }, enabled = hasBooks, onClick = { open = false; onShareText() })
            DropdownMenuItem(text = { Text("Save Backup File…") }, enabled = hasBooks, onClick = { open = false; onSaveBackup() })
        }
    }
}

@Composable
fun ImportProgressCard(progress: ImportProgress, onCancel: () -> Unit) {
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (progress.waiting) "Import paused, waiting for a connection" else "Importing ${progress.done + 1} of ${progress.total}",
                    fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                )
                progress.current?.takeIf { !progress.waiting }?.let {
                    Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            TextButton(onClick = onCancel) { Text("Cancel", color = Accent) }
        }
        Spacer(Modifier.height(8.dp))
        LinearProgressIndicator(
            progress = { if (progress.total == 0) 0f else progress.done / progress.total.toFloat() },
            color = Accent,
            trackColor = MaterialTheme.colorScheme.background,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(2.dp)),
        )
        Text(
            "You can keep reading. Shelf looks up one book at a time so Open Library doesn't turn it away.",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp),
        )
    }
}

@Composable
fun ImportReportCard(report: ImportReport, onDismiss: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val missing = report.notFound + report.notChecked
    Card {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (report.notChecked.isEmpty()) "Import finished" else "Import stopped",
                fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onDismiss) { Text("Done", color = Accent) }
        }
        Text(
            buildString {
                append(plural(report.added, "book") + " added")
                if (report.alreadyOnList > 0) append(" · ${report.alreadyOnList} already on your list")
                if (report.removed > 0) append(" · ${report.removed} removed")
            },
            fontSize = 14.sp,
        )
        if (report.notFound.isNotEmpty()) {
            Text(
                "${plural(report.notFound.size, "book")} ${were(report.notFound.size)} found on Open Library or Google Books. Search for ${if (report.notFound.size == 1) "it" else "them"} by hand, or check the spelling.",
                fontSize = 13.sp, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 6.dp),
            )
        }
        if (report.notChecked.isNotEmpty()) {
            Text(
                "${plural(report.notChecked.size, "book")} ${were(report.notChecked.size)} checked: Shelf couldn't reach Open Library. Import the list again to finish.",
                fontSize = 13.sp, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 6.dp),
            )
        }
        if (missing.isNotEmpty()) {
            Text(
                if (expanded) "Hide list" else "Show which",
                color = Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 6.dp).clickable { expanded = !expanded },
            )
            if (expanded) {
                Column(Modifier.padding(top = 4.dp).heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                    missing.forEach { Text("• $it", fontSize = 13.sp, modifier = Modifier.padding(vertical = 2.dp)) }
                }
            }
        }
    }
}

/** Merge (keep your list and add to it) or Replace (make your list match the import). */
@Composable
fun ImportChoiceDialog(list: ParsedList, currentCount: Int, onChoose: (ImportMode) -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Import ${plural(list.items.size, "book")}?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    buildString {
                        append("From a ${list.source}.")
                        if (list.skippedChecked > 0) append(" ${plural(list.skippedChecked, "ticked-off line")} left out.")
                    }
                )
                Text("Merge keeps your ${plural(currentCount, "book")} and adds the ones that are missing.")
                if (currentCount > 0) {
                    Text("Replace makes your list match the import: books that aren't in it are removed once it finishes. Finished books stay.")
                }
            }
        },
        confirmButton = {
            Row {
                if (currentCount > 0) {
                    TextButton(onClick = { onChoose(ImportMode.REPLACE) }) { Text("Replace", color = MaterialTheme.colorScheme.error) }
                }
                TextButton(onClick = { onChoose(ImportMode.MERGE) }) { Text("Merge", color = Accent, fontWeight = FontWeight.SemiBold) }
            }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel", color = Accent) } },
    )
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(16.dp),
    ) { content() }
}

private fun were(n: Int) = if (n == 1) "wasn't" else "weren't"

private fun plural(n: Int, word: String) = if (n == 1) "1 $word" else "$n ${word}s"
