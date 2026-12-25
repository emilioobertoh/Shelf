package app.shelf.ui

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.Manifest
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Build
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.shelf.data.BookEntity
import app.shelf.data.BookResult
import app.shelf.data.ListEntry
import app.shelf.data.ListMatching
import app.shelf.data.ListSort
import app.shelf.data.ReadingListEntity
import app.shelf.data.Recommendation
import app.shelf.reminder.ReadingReminder
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Want to Read: search Open Library by title, author or ISBN and keep a list of books to get. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReadingListScreen(
    viewModel: ReadingListViewModel,
    onBack: () -> Unit,
    onOpenBook: (BookEntity) -> Unit,
) {
    val entries by viewModel.entries.collectAsStateWithLifecycle()
    val library by viewModel.libraryBooks.collectAsStateWithLifecycle()
    val search by viewModel.search.collectAsStateWithLifecycle()
    val saved by viewModel.savedKeys.collectAsStateWithLifecycle()
    val adding by viewModel.adding.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val sort by viewModel.sort.collectAsStateWithLifecycle()
    val importProgress by viewModel.importProgress.collectAsStateWithLifecycle()
    val report by viewModel.report.collectAsStateWithLifecycle()
    val pendingImport by viewModel.pendingImport.collectAsStateWithLifecycle()
    var selected by remember { mutableStateOf<ListEntry?>(null) }
    val focus = LocalFocusManager.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val pickImport = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(viewModel::readImport)
    }
    val saveBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let(viewModel::exportBackup)
    }
    // Asked when an import starts, so the "finished" notification can be shown.
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            viewModel.clearMessage()
        }
    }

    BackHandler {
        if (search.query.isNotEmpty()) viewModel.setQuery("") else onBack()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to Library")
                }
                Text("Want to Read", fontSize = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                ListMenu(
                    importing = importProgress != null,
                    hasBooks = entries.isNotEmpty(),
                    onImport = { pickImport.launch(arrayOf("application/json", "text/*", "application/octet-stream")) },
                    onShareText = {
                        scope.launch {
                            val text = viewModel.exportText()
                            if (text.isBlank()) {
                                snackbar.showSnackbar("Every book on your list is finished.")
                                return@launch
                            }
                            val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                                .putExtra(Intent.EXTRA_SUBJECT, "Want to Read")
                                .putExtra(Intent.EXTRA_TEXT, text)
                            context.startActivity(Intent.createChooser(send, "Share reading list"))
                        }
                    },
                    onSaveBackup = { saveBackup.launch("Shelf reading list ${LocalDate.now()}.json") },
                )
            }
            TextField(
                value = search.query,
                onValueChange = viewModel::setQuery,
                placeholder = { Text("Title, author or ISBN") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    when {
                        search.loading -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        search.query.isNotEmpty() -> IconButton(onClick = { viewModel.setQuery("") }) {
                            Icon(Icons.Filled.Clear, contentDescription = "Clear search")
                        }
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    viewModel.searchNow()
                    focus.clearFocus()
                }),
                shape = RoundedCornerShape(14.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    cursorColor = Accent,
                ),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            )

            if (search.query.isEmpty()) {
                importProgress?.let { ImportProgressCard(it, onCancel = viewModel::cancelImport) }
                report?.takeIf { importProgress == null }?.let { ImportReportCard(it, onDismiss = viewModel::dismissReport) }
            }
            if (search.query.isNotEmpty()) {
                SearchResults(search, saved, adding, onAdd = viewModel::add)
            } else {
                SavedList(
                    entries,
                    sort = sort,
                    onSort = viewModel::setSort,
                    onSelect = { selected = it },
                    onOpenBook = onOpenBook,
                )
            }
        }
    }

    pendingImport?.let { list ->
        ImportChoiceDialog(
            list,
            currentCount = entries.size,
            onChoose = { mode ->
                if (Build.VERSION.SDK_INT >= 33 && !ReadingReminder.canNotify(context)) {
                    askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                viewModel.startImport(mode)
            },
            onCancel = viewModel::cancelPendingImport,
        )
    }

    selected?.let { entry ->
        // Keep the sheet in step with the list (e.g. the book turned up in the library).
        val current = entries.firstOrNull { it.entity.id == entry.entity.id } ?: entry
        ModalBottomSheet(
            onDismissRequest = { selected = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            var pairing by remember(entry.entity.id) { mutableStateOf(false) }
            if (pairing) {
                PairPicker(
                    current,
                    books = library,
                    onPick = { viewModel.pair(current, it); pairing = false },
                    onBack = { pairing = false },
                )
            } else {
                EntryDetails(
                    current,
                    canPair = library.isNotEmpty(),
                    onRead = { current.inLibrary?.let(onOpenBook); selected = null },
                    onSetFinished = { viewModel.setFinished(current, it); selected = null },
                    onPair = { pairing = true },
                    onRemove = { viewModel.remove(current.entity); selected = null },
                )
            }
        }
    }
}

@Composable
private fun SearchResults(
    search: SearchState,
    saved: Set<String>,
    adding: Set<String>,
    onAdd: (BookResult) -> Unit,
) {
    when {
        search.error != null -> Hint(search.error)
        search.searched && search.results.isEmpty() -> Hint("No books found for “${search.query.trim()}”.")
        else -> LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
            items(search.results, key = { it.key }) { result ->
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    BookCover(null, result.thumbnailUrl, result.title, Modifier.width(52.dp))
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(result.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 20.sp)
                        if (result.authors.isNotEmpty()) {
                            Text(result.authors.joinToString(", "), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        facts(result.year, result.pages)?.let {
                            Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    val isSaved = result.key in saved
                    Box(
                        Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(if (isSaved) MaterialTheme.colorScheme.surfaceVariant else Accent)
                            .clickable(enabled = !isSaved && result.key !in adding) { onAdd(result) },
                        contentAlignment = Alignment.Center,
                    ) {
                        when {
                            result.key in adding -> CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                            isSaved -> Icon(Icons.Filled.Check, contentDescription = "On your list", tint = Accent, modifier = Modifier.size(20.dp))
                            else -> Icon(Icons.Filled.Add, contentDescription = "Add to Want to Read", tint = Color.White, modifier = Modifier.size(22.dp))
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(start = 66.dp), color = MaterialTheme.colorScheme.surfaceVariant)
            }
            if (search.results.isNotEmpty()) item {
                Text(
                    if (search.results.any { it.key.startsWith("gb:") }) "Results from Google Books" else "Results from Open Library",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
        }
    }
}

@Composable
private fun SavedList(
    entries: List<ListEntry>,
    sort: ListSort,
    onSort: (ListSort) -> Unit,
    onSelect: (ListEntry) -> Unit,
    onOpenBook: (BookEntity) -> Unit,
) {
    if (entries.isEmpty()) {
        Hint("Search for books you'd like to read by title, author or ISBN, and tap + to add them here.")
        return
    }
    val (finished, toRead) = remember(entries) {
        val (done, open) = entries.partition { it.finishedAt != null }
        done.sortedByDescending { it.finishedAt } to open
    }
    LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp)) {
        item(key = "header") {
            Row(Modifier.fillMaxWidth().padding(bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when (toRead.size) {
                        0 -> "Nothing left to read"
                        1 -> "1 book"
                        else -> "${toRead.size} books"
                    },
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                SortMenu(sort, ListSort.entries, { it.label }, onSort)
            }
        }
        items(toRead, key = { it.entity.id }, contentType = { "book" }) { entry ->
            SavedRow(entry, onSelect, onOpenBook, Modifier.animateItem())
        }
        if (finished.isNotEmpty()) {
            item(key = "finished") {
                Row(
                    Modifier.animateItem().fillMaxWidth().padding(top = 28.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Finished", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Text(
                        if (finished.size == 1) "1 book" else "${finished.size} books",
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(finished, key = { it.entity.id }, contentType = { "book" }) { entry ->
                SavedRow(entry, onSelect, onOpenBook, Modifier.animateItem())
            }
        }
    }
}

@Composable
private fun SavedRow(entry: ListEntry, onSelect: (ListEntry) -> Unit, onOpenBook: (BookEntity) -> Unit, modifier: Modifier) {
    val e = entry.entity
    val finishedAt = entry.finishedAt
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().clickable { onSelect(entry) }.padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BookCover(e.coverPath, null, e.title, Modifier.width(56.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(e.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 20.sp)
                e.authors?.let {
                    Text(it, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                (finishedAt?.let(::finishedOn) ?: facts(e.year, e.pages))?.let {
                    Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            entry.inLibrary?.takeIf { finishedAt == null }?.let { book ->
                Spacer(Modifier.width(10.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(Accent)
                        .clickable { onOpenBook(book) }
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                ) { Text("Read", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
            }
        }
        HorizontalDivider(Modifier.padding(start = 70.dp), color = MaterialTheme.colorScheme.surfaceVariant)
    }
}

@Composable
private fun EntryDetails(
    entry: ListEntry,
    canPair: Boolean,
    onRead: () -> Unit,
    onSetFinished: (Boolean) -> Unit,
    onPair: () -> Unit,
    onRemove: () -> Unit,
) {
    val e = entry.entity
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp)
            .padding(bottom = 32.dp),
    ) {
        Row {
            BookCover(e.coverPath, null, e.title, Modifier.width(104.dp))
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f)) {
                Text(e.title, fontSize = 20.sp, fontWeight = FontWeight.Bold, lineHeight = 24.sp)
                e.authors?.let {
                    Spacer(Modifier.height(4.dp))
                    Text(it, fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(8.dp))
                listOfNotNull(facts(e.year, e.pages), e.isbn?.let { "ISBN $it" }).forEach {
                    Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                entry.finishedAt?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(finishedOn(it), fontSize = 13.sp, color = Accent, fontWeight = FontWeight.SemiBold)
                }
                entry.inLibrary?.let { book ->
                    Spacer(Modifier.height(8.dp))
                    // Names the book when it's called something else, so a wrong pairing is easy to spot.
                    Text(
                        if (book.title.equals(e.title, ignoreCase = true)) "In your library" else "In your library as “${book.title}”",
                        fontSize = 13.sp, color = Accent, fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        e.description?.let {
            Spacer(Modifier.height(18.dp))
            ExpandableDescription(it, resetKey = e.id)
        }
        Spacer(Modifier.height(24.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (entry.inLibrary != null) {
                Button(onClick = onRead, colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color.White)) { Text("Read Now") }
            }
            RecommendButton(
                book = {
                    Recommendation(
                        title = e.title,
                        author = e.authors,
                        key = e.key.takeIf { it.startsWith("ol:") || it.startsWith("gb:") },
                        isbn = e.isbn,
                        year = e.year,
                        pages = e.pages,
                    )
                },
                coverPath = e.coverPath,
            )
        }
        val finished = entry.finishedAt != null
        TextButton(onClick = { onSetFinished(!finished) }, modifier = Modifier.padding(top = 8.dp)) {
            Text(if (finished) "Mark as Not Finished" else "Mark as Finished", color = Accent)
        }
        if (canPair) {
            TextButton(onClick = onPair) {
                Text(if (entry.inLibrary != null) "Change Paired Book" else "Pair with a Library Book", color = Accent)
            }
        }
        TextButton(onClick = onRemove) {
            Text("Remove from Want to Read", color = MaterialTheme.colorScheme.error)
        }
    }
}

/** Chooses the library book an entry stands for, when the title and author didn't match by themselves. */
@Composable
private fun PairPicker(entry: ListEntry, books: List<BookEntity>, onPick: (BookEntity?) -> Unit, onBack: () -> Unit) {
    val candidates = remember(entry.entity, books) { ListMatching.candidates(entry.entity, books) }
    val current = entry.inLibrary?.id
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 12.dp, end = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to details") }
            Text("Pair with a Library Book", fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        Text(
            "Choose the book in your library that is “${entry.entity.title}”.",
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        LazyColumn(contentPadding = PaddingValues(bottom = 32.dp)) {
            if (current != null) item(key = "none") {
                Text(
                    "Not in My Library",
                    color = Accent,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.fillMaxWidth().clickable { onPick(null) }.padding(horizontal = 24.dp, vertical = 16.dp),
                )
            }
            items(candidates, key = { it.id }) { book ->
                Row(
                    Modifier.fillMaxWidth().clickable { onPick(book) }.padding(horizontal = 24.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BookCover(book.coverPath, null, book.title, Modifier.width(44.dp))
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(book.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 20.sp)
                        book.author?.let {
                            Text(it, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (book.id == current) {
                        Spacer(Modifier.width(10.dp))
                        Icon(Icons.Filled.Check, contentDescription = "Paired", tint = Accent)
                    }
                }
            }
        }
    }
}

/** The Want to Read row on the library screen: the books still to read. */
@Composable
fun WantToReadRow(list: List<ListEntry>, onSeeAll: () -> Unit, onOpenBook: (BookEntity) -> Unit) {
    val entries = remember(list) { list.filter { it.finishedAt == null } }
    Column {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onSeeAll).padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Want to Read", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(if (list.isEmpty()) "Find Books ›" else "See All ›", color = Accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
        if (entries.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 2.dp,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).clickable(onClick = onSeeAll),
            ) {
                Text(
                    "Keep a list of books to get next. Search by title, author or ISBN.",
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(18.dp),
                )
            }
            return
        }
        Spacer(Modifier.height(10.dp))
        // A lazy row keeps the book that was first in view, so a book added in front would sit
        // just off-screen to the left. Scroll back to it whenever a new book becomes the first.
        val rowState = rememberLazyListState()
        val firstId = entries.first().entity.id
        var seenFirst by remember { mutableStateOf(firstId) }
        LaunchedEffect(firstId) {
            if (firstId != seenFirst) {
                seenFirst = firstId
                rowState.animateScrollToItem(0)
            }
        }
        val shown = entries.take(12)
        // Every tile keeps room for two title lines, and for "In Library" if any book has it, so
        // the row stays the same height as it scrolls and the section below doesn't move.
        val anyInLibrary = shown.any { it.inLibrary != null }
        LazyRow(state = rowState, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            items(shown, key = { it.entity.id }) { entry ->
                Column(
                    Modifier.width(92.dp).clickable {
                        val book = entry.inLibrary
                        if (book != null) onOpenBook(book) else onSeeAll()
                    },
                ) {
                    BookCover(entry.entity.coverPath, null, entry.entity.title, Modifier.fillMaxWidth())
                    Spacer(Modifier.height(6.dp))
                    Text(entry.entity.title, fontSize = 12.sp, fontWeight = FontWeight.Medium, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 15.sp)
                    if (anyInLibrary) {
                        Text(if (entry.inLibrary != null) "In Library" else "", fontSize = 11.sp, color = Accent, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

/** A long description cut to seven lines, with More / Less. [resetKey] resets it for another book. */
@Composable
internal fun ExpandableDescription(text: String, resetKey: Any) {
    var expanded by remember(resetKey) { mutableStateOf(false) }
    var overflows by remember(resetKey) { mutableStateOf(false) }
    Column(Modifier.clickable(enabled = overflows || expanded) { expanded = !expanded }) {
        Text(
            text,
            fontSize = 15.sp,
            lineHeight = 22.sp,
            maxLines = if (expanded) Int.MAX_VALUE else 7,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { layout -> if (!expanded) overflows = layout.hasVisualOverflow },
        )
        if (overflows || expanded) {
            Text(
                if (expanded) "Less" else "More",
                color = Accent,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        textAlign = TextAlign.Center,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 40.dp),
    )
}

internal fun facts(year: Int?, pages: Int?): String? =
    listOfNotNull(year?.toString(), pages?.let { "$it pages" }).joinToString(" · ").ifBlank { null }

/** Search thumbnails already fetched, so scrolling back doesn't download them again. */
private val thumbnails = LruCache<String, ImageBitmap>(80)

/** A cover from a saved file or a URL, with a plain generated cover while loading or if there is none. */
@Composable
internal fun BookCover(path: String?, url: String?, title: String, modifier: Modifier) {
    // Every caller shows covers at 104 dp or less, so they can share one decoded copy.
    val saved by rememberCover(path, 104.dp)
    val thumbnail by produceState(url?.let { thumbnails.get(it) }, path, url) {
        if (value != null || path != null) return@produceState
        value = withContext(Dispatchers.IO) {
            when {
                url != null -> runCatching {
                    val conn = URL(url).openConnection() as HttpURLConnection
                    conn.connectTimeout = 10_000
                    conn.readTimeout = 15_000
                    try {
                        conn.inputStream.use { BitmapFactory.decodeStream(it) }
                            ?.takeIf { it.width > 2 } // Open Library's "no cover" is a 1×1 image
                            ?.asImageBitmap()
                            ?.also { thumbnails.put(url, it) }
                    } finally {
                        conn.disconnect()
                    }
                }.getOrNull()
                else -> null
            }
        }
    }
    val shape = RoundedCornerShape(5.dp)
    Box(
        modifier
            .aspectRatio(2f / 3f)
            .shadow(4.dp, shape)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        val image = saved.bitmap ?: thumbnail
        if (image != null) {
            Image(image, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else if (!saved.loading) {
            Box(
                Modifier.fillMaxSize()
                    .background(Brush.verticalGradient(listOf(Color(0xFFD9DEE6), Color(0xFF9AA6B8))))
                    .padding(6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(title, color = Color(0xFF26303D), fontSize = 10.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 5, overflow = TextOverflow.Ellipsis, lineHeight = 12.sp)
            }
        }
    }
}
