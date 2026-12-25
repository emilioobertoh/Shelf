package app.shelf.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.shelf.OpenBook
import app.shelf.data.BookEntity
import app.shelf.data.BookResult
import app.shelf.data.Goals
import app.shelf.data.LibraryLayout
import app.shelf.data.LibrarySort
import app.shelf.data.ListMatching
import app.shelf.data.sortedFor
import app.shelf.data.Reminder
import app.shelf.reminder.ReadingReminder
import app.shelf.data.ReadingStats
import app.shelf.data.StatsCalculator
import app.shelf.data.locator
import app.shelf.shelf
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import android.os.SystemClock
import app.shelf.reader.PageThemes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import org.readium.r2.shared.publication.services.positions

/** What Open Library knows about a library book, for its details sheet and recommendations. */
data class OnlineDetails(val result: BookResult?, val description: String?)

class LibraryViewModel(app: Application) : AndroidViewModel(app) {
    private val shelf = app.shelf

    /** Lookups already done this session, so reopening a book's details doesn't search again. */
    private val lookups = mutableMapOf<Long, OnlineDetails>()

    /**
     * Finds a library book on Open Library (or Google Books) by its title and author, for the
     * description, year and pages. Only the title and author leave the phone. Null when offline.
     */
    suspend fun onlineDetails(book: BookEntity): OnlineDetails? {
        lookups[book.id]?.let { return it }
        return runCatching {
            val result = shelf.bookSearch.match(book.title, book.author, null)
            OnlineDetails(result, result?.let { shelf.bookSearch.details(it).description })
        }.getOrNull()?.also { lookups[book.id] = it }
    }

    val sort: StateFlow<LibrarySort> =
        shelf.settings.librarySort.stateIn(viewModelScope, SharingStarted.Eagerly, LibrarySort.RECENT)

    /** All Books in the chosen order. */
    val books: StateFlow<List<BookEntity>> =
        combine(shelf.db.books().observeLibrary(), shelf.settings.librarySort) { books, sort -> books.sortedFor(sort) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** The unfinished book opened most recently, whatever the sort order. */
    val continueReading: StateFlow<BookEntity?> =
        shelf.db.books().observeLibrary()
            .map { books -> books.firstOrNull { it.lastOpenedAt != null && it.finishedAt == null } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    fun setSort(sort: LibrarySort) {
        viewModelScope.launch { shelf.settings.setLibrarySort(sort) }
    }

    val libraryFolder: StateFlow<String?> =
        shelf.settings.libraryTreeUri.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /**
     * True once the saved folder is known, so the launch screen can stay up until then
     * instead of flashing "Choose Folder" before the library appears.
     */
    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    init {
        viewModelScope.launch {
            if (shelf.settings.libraryTreeUri.first() != null) libraryFolder.first { it != null }
            _ready.value = true
        }
    }

    val goals: StateFlow<Goals> =
        shelf.settings.goals.stateIn(viewModelScope, SharingStarted.Eagerly, Goals())

    val layout: StateFlow<LibraryLayout> =
        shelf.settings.layout.stateIn(viewModelScope, SharingStarted.Eagerly, LibraryLayout.GRID)

    val reminder: StateFlow<Reminder> =
        shelf.settings.reminder.stateIn(viewModelScope, SharingStarted.Eagerly, Reminder())

    fun setLayout(layout: LibraryLayout) {
        viewModelScope.launch { shelf.settings.setLayout(layout) }
    }

    fun saveReminder(reminder: Reminder) {
        viewModelScope.launch {
            shelf.settings.saveReminder(reminder)
            ReadingReminder.schedule(getApplication(), reminder)
        }
    }

    /** Opens a book by id (from the reminder notification). */
    fun openById(id: Long, onReady: () -> Unit) {
        viewModelScope.launch {
            val book = shelf.db.books().get(id)
            if (book == null || book.missing) {
                _message.value = "That book is no longer in your library"
                return@launch
            }
            open(book, onReady)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val stats: StateFlow<ReadingStats?> = flow {
        // Worked out each time the library comes back on screen, so a new day or year counts.
        val year = LocalDate.now().year
        val zone = ZoneId.systemDefault()
        val from = LocalDate.of(year, 1, 1).atStartOfDay(zone).toInstant().toEpochMilli()
        val until = LocalDate.of(year + 1, 1, 1).atStartOfDay(zone).toInstant().toEpochMilli()
        emitAll(combine(
            shelf.db.sessions().observeDailyTotals(),
            shelf.settings.goals,
            shelf.db.books().observeAll(),
            shelf.db.readingList().observe(),
        ) { totals, goals, books, list ->
            StatsCalculator.compute(totals, goals, ListMatching.finishedBetween(list, books, from, until))
        }.flowOn(Dispatchers.Default))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _scanning = MutableStateFlow(false)
    val scanning = _scanning.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()
    fun clearMessage() { _message.value = null }

    /** The book being opened, shown as its cover over the library until the reader takes over. */
    private val _opening = MutableStateFlow<Opening?>(null)
    val opening = _opening.asStateFlow()

    /** The reader is showing, so the cover over the library can go. */
    fun openingHandedOff() { _opening.value = null }

    /** A book is loading; ignores taps on others meanwhile. */
    private var loading = false

    init {
        // Pick up new or removed files every time the app starts.
        viewModelScope.launch {
            shelf.settings.libraryTreeUri.first()?.let { scan(Uri.parse(it), quiet = true) }
        }
    }

    fun onFolderChosen(uri: Uri) {
        val resolver = getApplication<Application>().contentResolver
        runCatching {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        viewModelScope.launch {
            shelf.settings.setLibraryTreeUri(uri.toString())
            scan(uri, quiet = false)
        }
    }

    fun rescan() {
        val uri = libraryFolder.value ?: return
        viewModelScope.launch { scan(Uri.parse(uri), quiet = false) }
    }

    private suspend fun scan(uri: Uri, quiet: Boolean) {
        if (_scanning.value) return
        _scanning.value = true
        try {
            val result = shelf.scanner.scan(uri)
            if (!quiet || result.added > 0 || result.failed > 0) {
                _message.value = buildString {
                    append(
                        when (result.added) {
                            0 -> "No new books"
                            1 -> "Added 1 book"
                            else -> "Added ${result.added} books"
                        }
                    )
                    if (result.failed > 0) append(" · ${result.failed} couldn't be opened")
                }
            }
        } finally {
            _scanning.value = false
        }
    }

    fun setFinished(book: BookEntity, finished: Boolean) {
        viewModelScope.launch {
            if (finished) {
                shelf.db.books().setFinished(book.id, System.currentTimeMillis())
            } else {
                // Other copies and its Want to Read entry would otherwise keep it finished.
                val books = shelf.db.books().all()
                ListMatching.copies(book, books).forEach { shelf.db.books().setFinished(it.id, null) }
                ListMatching.match(shelf.db.readingList().all(), books)
                    .filter { it.book?.id == book.id && it.entity.finishedAt != null }
                    .forEach { shelf.db.readingList().setFinished(it.entity.id, null) }
            }
        }
    }

    fun saveGoals(goals: Goals) {
        viewModelScope.launch { shelf.settings.saveGoals(goals) }
    }

    /** Opens the EPUB with Readium and hands it to the reader. Calls [onReady] on success. */
    fun open(book: BookEntity, onReady: () -> Unit) {
        if (_opening.value != null || loading) return
        loading = true
        viewModelScope.launch {
            var handedOff = false
            try {
                val settings = shelf.settings.reader.first()
                val cover = book.coverPath?.let { path ->
                    Covers.load(path, Int.MAX_VALUE)
                }
                val scene = Opening(book.title, cover, PageThemes.byId(settings.themeId).background)
                _opening.value = scene
                val shownAt = SystemClock.uptimeMillis()
                shelf.openBook?.let {
                    it.publication.close()
                    shelf.openBook = null
                }
                val publication = shelf.readium.open(Uri.parse(book.uri))
                if (publication == null) {
                    _message.value = "Couldn't open “${book.title}”. Was the file moved?"
                    return@launch
                }
                val positions = runCatching { publication.positions() }.getOrDefault(emptyList())
                shelf.openBook = OpenBook(
                    bookId = book.id,
                    title = book.title,
                    publication = publication,
                    initialLocator = book.locator(),
                    positions = positions,
                    settings = settings,
                    opening = scene,
                )
                shelf.db.books().markOpened(book.id, System.currentTimeMillis())
                // Let the cover finish coming up, so the reader starts from where it stopped.
                delay((OPENING_IN_MS - (SystemClock.uptimeMillis() - shownAt)).coerceAtLeast(0L))
                onReady()
                handedOff = true
            } finally {
                loading = false
                // On success the cover stays until the reader is showing (see openingHandedOff).
                if (!handedOff) _opening.value = null
            }
        }
    }
}
