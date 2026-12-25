package app.shelf.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.shelf.data.BookEntity
import app.shelf.data.Recommendation
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt

/** A library book's details, opened with a long press: what Open Library knows, and Recommend. */
@Composable
fun LibraryBookDetails(
    book: BookEntity,
    viewModel: LibraryViewModel,
    onRead: () -> Unit,
    onSetFinished: (Boolean) -> Unit,
) {
    // Null while looking; then the details, or an empty result when offline or not found.
    val online by produceState<OnlineDetails?>(null, book.id) {
        value = viewModel.onlineDetails(book) ?: OnlineDetails(null, null)
    }
    val looking = online == null
    val found = online?.result

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(bottom = 32.dp),
    ) {
        Row {
            BookCover(book.coverPath, null, book.title, Modifier.width(104.dp))
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f)) {
                Text(book.title, fontSize = 20.sp, fontWeight = FontWeight.Bold, lineHeight = 24.sp)
                book.author?.let {
                    Spacer(Modifier.height(4.dp))
                    Text(it, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(8.dp))
                facts(found?.year, found?.pages)?.let {
                    Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(status(book), fontSize = 13.sp, color = Accent, fontWeight = FontWeight.SemiBold)
            }
        }
        when {
            looking -> Row(Modifier.padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("Looking up details…", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            online?.description != null -> {
                Spacer(Modifier.height(18.dp))
                ExpandableDescription(online!!.description!!, resetKey = book.id)
            }
        }
        Spacer(Modifier.height(24.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onRead, colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color.White)) {
                Text(if (book.lastOpenedAt == null || book.finishedAt != null) "Read Now" else "Continue")
            }
            RecommendButton(
                book = {
                    // The Open Library id when it was found, so your friend's Shelf doesn't have to search.
                    Recommendation(
                        title = book.title,
                        author = book.author,
                        key = found?.key,
                        isbn = found?.isbn,
                        year = found?.year,
                        pages = found?.pages,
                    )
                },
                coverPath = book.coverPath,
            )
        }
        TextButton(onClick = { onSetFinished(book.finishedAt == null) }, modifier = Modifier.padding(top = 8.dp)) {
            Text(if (book.finishedAt == null) "Mark as Finished" else "Mark as Not Finished", color = Accent)
        }
    }
}

/** "Finished 15 Nov 2026". */
internal fun finishedOn(time: Long): String = "Finished " + Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate()
    .format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))

private fun status(book: BookEntity): String = when {
    book.finishedAt != null -> finishedOn(book.finishedAt)
    book.lastOpenedAt == null -> "New"
    else -> "${(book.progress * 100).roundToInt()}% read"
}
