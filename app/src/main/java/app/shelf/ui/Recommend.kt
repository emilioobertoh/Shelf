package app.shelf.ui

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import app.shelf.data.Recommendation
import app.shelf.shelf
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A Recommend button: asks for your name the first time, then opens the share sheet. */
@Composable
fun RecommendButton(book: () -> Recommendation, coverPath: String?) {
    val context = LocalContext.current
    val settings = context.shelf.settings
    val scope = rememberCoroutineScope()
    var askName by remember { mutableStateOf(false) }

    OutlinedButton(onClick = {
        scope.launch {
            val name = settings.senderName.first()
            if (name == null) askName = true else shareRecommendation(context, book().copy(from = name.ifBlank { null }), coverPath)
        }
    }) {
        Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("Recommend")
    }

    if (askName) {
        SenderNameDialog(
            initial = "",
            onSave = { name ->
                askName = false
                scope.launch {
                    settings.setSenderName(name)
                    shareRecommendation(context, book().copy(from = name.trim().ifBlank { null }), coverPath)
                }
            },
            onCancel = { askName = false },
        )
    }
}

/** "Your name": shown before the first recommendation, and from the library menu to change it. */
@Composable
fun SenderNameDialog(initial: String, onSave: (String) -> Unit, onCancel: () -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Your name") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Recommendations say who they're from, like “$EXAMPLE_NAME recommends Dune”. Leave it empty to send them without a name.")
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(60) },
                    singleLine = true,
                    placeholder = { Text("First name") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(name) }) { Text("Done", color = Accent, fontWeight = FontWeight.SemiBold) } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel", color = Accent) } },
    )
}

private const val EXAMPLE_NAME = "Ana"

/**
 * Opens the share sheet with the cover image, a line about the book and the link.
 * Messaging apps such as WhatsApp send the text as the image's caption.
 */
suspend fun shareRecommendation(context: Context, rec: Recommendation, coverPath: String?) {
    val image = withContext(Dispatchers.IO) {
        runCatching {
            val source = coverPath?.let(::File)?.takeIf { it.exists() } ?: return@runCatching null
            val dir = File(context.cacheDir, "shared").apply { mkdirs() }
            dir.listFiles { f -> f.name.startsWith("recommend-") }?.forEach { it.delete() }
            // Named after the book, since some apps show the file name.
            val safe = rec.title.replace(Regex("[^\\p{L}\\p{N} ]"), "").trim().take(40).ifBlank { "book" }
            val out = File(dir, "recommend-$safe.jpg")
            source.copyTo(out, overwrite = true)
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", out)
        }.getOrNull()
    }
    val send = Intent(Intent.ACTION_SEND).apply {
        putExtra(Intent.EXTRA_TEXT, rec.message())
        putExtra(Intent.EXTRA_SUBJECT, rec.title)
        if (image != null) {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, image)
            clipData = ClipData.newRawUri(rec.title, image)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } else {
            type = "text/plain"
        }
    }
    context.startActivity(Intent.createChooser(send, "Recommend “${rec.title}”"))
}

/** The card a recommendation link opens: the book, who sent it, and Add to Want to Read. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IncomingRecommendationSheet(viewModel: ReadingListViewModel, onShowList: () -> Unit) {
    val incoming by viewModel.incoming.collectAsStateWithLifecycle()
    val entries by viewModel.entries.collectAsStateWithLifecycle()
    val library by viewModel.libraryBooks.collectAsStateWithLifecycle()
    val inc = incoming ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var adding by remember(inc) { mutableStateOf(false) }

    val rec = inc.rec
    val result = inc.result
    val onList = entries.firstOrNull { viewModel.sameBook(it.entity, rec, result) }
    val inLibrary = library.firstOrNull { viewModel.sameBook(it, rec) }

    ModalBottomSheet(
        onDismissRequest = viewModel::dismissIncoming,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 32.dp)) {
            Text(
                "${rec.from ?: "Your friend"} recommends",
                fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(14.dp))
            Row {
                BookCover(onList?.entity?.coverPath ?: inLibrary?.coverPath, result?.coverUrl ?: result?.thumbnailUrl, rec.title, Modifier.width(104.dp))
                Spacer(Modifier.width(18.dp))
                Column(Modifier.weight(1f)) {
                    Text(result?.title ?: rec.title, fontSize = 20.sp, fontWeight = FontWeight.Bold, lineHeight = 24.sp)
                    val authors = result?.authors?.joinToString(", ")?.ifBlank { null } ?: rec.author
                    authors?.let {
                        Spacer(Modifier.height(4.dp))
                        Text(it, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    facts(result?.year ?: rec.year, result?.pages ?: rec.pages)?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(8.dp))
                    when {
                        onList != null -> Text(if (onList.finishedAt != null) "You've finished this book" else "Already on your Want to Read list", fontSize = 13.sp, color = Accent, fontWeight = FontWeight.SemiBold)
                        inLibrary != null -> Text("Already in your library", fontSize = 13.sp, color = Accent, fontWeight = FontWeight.SemiBold)
                        inc.looking -> Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("Looking it up…", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        inc.failed -> Text("Couldn't reach Open Library. You can still add it; the details will be missing.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        result == null -> Text("Not found on Open Library or Google Books. You can still add it with the title and author.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (onList != null) {
                    Button(
                        onClick = { viewModel.dismissIncoming(); onShowList() },
                        colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color.White),
                    ) { Text("Show Want to Read") }
                } else {
                    Button(
                        enabled = !inc.looking && !adding,
                        onClick = {
                            adding = true
                            scope.launch {
                                val added = viewModel.acceptIncoming()
                                Toast.makeText(context, if (added) "Added to Want to Read" else "Couldn't add the book.", Toast.LENGTH_SHORT).show()
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color.White),
                    ) {
                        if (adding) CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                        else Text("Add to Want to Read")
                    }
                }
                TextButton(onClick = viewModel::dismissIncoming) { Text(if (onList != null) "Close" else "Not Now", color = Accent) }
            }
        }
    }
}
