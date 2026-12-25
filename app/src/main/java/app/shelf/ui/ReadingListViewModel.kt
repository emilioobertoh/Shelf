package app.shelf.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import app.shelf.data.Alphabetical
import app.shelf.data.BookEntity
import app.shelf.data.BookResult
import app.shelf.data.ListEntry
import app.shelf.data.ListMatching
import app.shelf.data.ListSort
import app.shelf.data.ListTransfer
import app.shelf.data.ParsedList
import app.shelf.data.ReadingListEntity
import app.shelf.data.Recommendation
import app.shelf.data.Titles.normalizeTitle
import app.shelf.data.Titles.sameAuthor
import app.shelf.data.Titles.sameTitle
import app.shelf.importer.ImportMode
import app.shelf.importer.ImportReport
import app.shelf.importer.ListImport
import app.shelf.shelf
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** A recommendation link that was opened, while it's looked up and until it's added or dismissed. */
data class IncomingRecommendation(
    val rec: Recommendation,
    val result: BookResult? = null,
    val looking: Boolean = true,
    /** Open Library couldn't be reached. */
    val failed: Boolean = false,
)

/** A running import, for the progress bar. [waiting] while it's paused for the connection. */
data class ImportProgress(val done: Int, val total: Int, val current: String?, val waiting: Boolean)

data class SearchState(
    val query: String = "",
    val loading: Boolean = false,
    val results: List<BookResult> = emptyList(),
    val error: String? = null,
    /** True once a search for [query] has finished, so "No results" can show. */
    val searched: Boolean = false,
)

class ReadingListViewModel(app: Application) : AndroidViewModel(app) {
    private val shelf = app.shelf
    private val dao = shelf.db.readingList()

    val entries: StateFlow<List<ListEntry>> =
        combine(dao.observe(), shelf.db.books().observeAll(), shelf.settings.listSort) { list, books, sort ->
            val sorted = when (sort) {
                ListSort.NEWEST -> list // the query is newest first
                ListSort.OLDEST -> list.sortedBy { it.addedAt }
                ListSort.TITLE -> list.sortedWith(Alphabetical.byTitle { it.title })
            }
            ListMatching.match(sorted, books)
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val sort: StateFlow<ListSort> =
        shelf.settings.listSort.stateIn(viewModelScope, SharingStarted.Eagerly, ListSort.NEWEST)

    fun setSort(sort: ListSort) {
        viewModelScope.launch { shelf.settings.setListSort(sort) }
    }

    /** Keys already on the list, to show a check instead of + in the results. */
    val savedKeys: StateFlow<Set<String>> =
        entries.map { list -> list.map { it.entity.key }.toSet() }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    private val _search = MutableStateFlow(SearchState())
    val search = _search.asStateFlow()

    private val _adding = MutableStateFlow<Set<String>>(emptySet())
    val adding = _adding.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()
    fun clearMessage() { _message.value = null }

    private var searchJob: Job? = null

    // ---- Import and export ----

    /** A list read from a file or shared text, waiting for Merge or Replace. */
    private val _pendingImport = MutableStateFlow<ParsedList?>(null)
    val pendingImport = _pendingImport.asStateFlow()

    private val _report = MutableStateFlow<ImportReport?>(ListImport.report(app))
    val report: StateFlow<ImportReport?> = _report.asStateFlow()

    val importProgress: StateFlow<ImportProgress?> =
        WorkManager.getInstance(app).getWorkInfosForUniqueWorkFlow(ListImport.WORK_NAME)
            .map { infos ->
                val info = infos.firstOrNull() ?: return@map null
                when (info.state) {
                    WorkInfo.State.RUNNING -> {
                        val total = info.progress.getInt(ListImport.KEY_TOTAL, 0)
                        if (total == 0) savedProgress(waiting = false)
                        else ImportProgress(
                            info.progress.getInt(ListImport.KEY_DONE, 0), total,
                            info.progress.getString(ListImport.KEY_CURRENT), waiting = false,
                        )
                    }
                    WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> savedProgress(waiting = true)
                    else -> {
                        _report.value = ListImport.report(app)
                        null
                    }
                }
            }
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Progress from the saved job, for when the worker isn't running right now. */
    private fun savedProgress(waiting: Boolean): ImportProgress? = runCatching {
        val job = JSONObject(ListImport.jobFile(getApplication()).readText())
        ImportProgress(job.getJSONArray("outcomes").length(), job.getJSONArray("items").length(), null, waiting)
    }.getOrNull()

    fun readImport(uri: Uri) {
        viewModelScope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    getApplication<Application>().contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }
                }.getOrNull()
            }
            if (text == null) _message.value = "Couldn't open that file." else readImportText(text)
        }
    }

    fun readImportText(text: String) {
        viewModelScope.launch {
            withContext(Dispatchers.Default) { runCatching { ListTransfer.parse(text) } }
                .onSuccess { _pendingImport.value = it }
                .onFailure { _message.value = it.message ?: "Couldn't read that list." }
        }
    }

    fun cancelPendingImport() { _pendingImport.value = null }

    fun startImport(mode: ImportMode) {
        val list = _pendingImport.value ?: return
        _pendingImport.value = null
        _report.value = null
        viewModelScope.launch(Dispatchers.IO) { ListImport.start(getApplication(), list, mode) }
    }

    fun cancelImport() = ListImport.cancel(getApplication())

    fun dismissReport() {
        ListImport.dismissReport(getApplication())
        _report.value = null
    }

    private suspend fun loadEntries() = ListMatching.match(dao.all(), shelf.db.books().all())

    /** "Title — Author" lines of the books still to read, for the share sheet (a Keep note, a message…). */
    suspend fun exportText(): String = withContext(Dispatchers.IO) {
        ListTransfer.exportText(loadEntries().filter { it.finishedAt == null }.map { it.entity })
    }

    fun exportBackup(uri: Uri) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val json = ListTransfer.exportJson(loadEntries().map { it.entity.copy(finishedAt = it.finishedAt) })
                    getApplication<Application>().contentResolver.openOutputStream(uri, "wt")!!.use { it.write(json.encodeToByteArray()) }
                }.isSuccess
            }
            _message.value = if (ok) "Backup saved" else "Couldn't save the backup."
        }
    }

    // ---- Recommendations ----

    val libraryBooks: StateFlow<List<BookEntity>> =
        shelf.db.books().observeLibrary().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _incoming = MutableStateFlow<IncomingRecommendation?>(null)
    val incoming = _incoming.asStateFlow()

    /** A recommendation link was opened: show it and look the book up. */
    fun openRecommendation(rec: Recommendation) {
        val incoming = IncomingRecommendation(rec)
        _incoming.value = incoming
        viewModelScope.launch {
            val search = shelf.bookSearch
            val found = runCatching {
                if (rec.key != null) {
                    // The sender's Shelf already identified it; only the cover is needed.
                    BookResult(rec.key, rec.title, listOfNotNull(rec.author), rec.year, rec.pages, rec.isbn, null, search.coverFor(rec.key))
                } else {
                    search.match(rec.title, rec.author, rec.isbn)
                }
            }
            _incoming.update {
                if (it !== incoming) it
                else it.copy(result = found.getOrNull(), looking = false, failed = found.isFailure)
            }
        }
    }

    fun dismissIncoming() { _incoming.value = null }

    /** Adds the open recommendation to Want to Read. False if it couldn't be saved. */
    suspend fun acceptIncoming(): Boolean {
        val inc = _incoming.value ?: return false
        val rec = inc.rec
        val now = System.currentTimeMillis()
        val ok = runCatching {
            val entity = inc.result?.let { runCatching { shelf.bookSearch.entityFor(it, now) }.getOrNull() }
                ?: ReadingListEntity(
                    // Not found online: keyed by title and author so the same book isn't added twice.
                    key = "link:" + normalizeTitle(rec.title) + "|" + (rec.author?.let(::normalizeTitle) ?: ""),
                    title = rec.title,
                    authors = rec.author,
                    year = rec.year,
                    pages = rec.pages,
                    isbn = rec.isbn,
                    description = null,
                    coverPath = null,
                    addedAt = now,
                )
            dao.insert(entity)
        }.isSuccess
        if (_incoming.value === inc) _incoming.value = null
        return ok
    }

    /** Whether a list entry is the recommended book: same id, same ISBN, or same title and author. */
    fun sameBook(entry: ReadingListEntity, rec: Recommendation, result: BookResult?): Boolean =
        (result != null && entry.key == result.key) || (rec.key != null && entry.key == rec.key) ||
            (rec.isbn != null && entry.isbn == rec.isbn) ||
            (sameTitle(entry.title, rec.title) && sameAuthor(entry.authors, rec.author))

    fun sameBook(book: BookEntity, rec: Recommendation): Boolean =
        sameTitle(book.title, rec.title) && sameAuthor(book.author, rec.author)

    /** Searches as you type, after a short pause. */
    fun setQuery(query: String) {
        _search.update { it.copy(query = query, error = null) }
        searchJob?.cancel()
        if (query.isBlank()) {
            _search.value = SearchState()
            return
        }
        searchJob = viewModelScope.launch {
            delay(450)
            runSearch(query)
        }
    }

    /** Searches straight away (keyboard search button). */
    fun searchNow() {
        val query = _search.value.query
        if (query.isBlank()) return
        searchJob?.cancel()
        searchJob = viewModelScope.launch { runSearch(query) }
    }

    private suspend fun runSearch(query: String) {
        if (query.trim().length < 2) return
        _search.update { it.copy(loading = true) }
        val result = runCatching { shelf.bookSearch.search(query) }
        if (_search.value.query != query) return
        _search.value = SearchState(
            query = query,
            results = result.getOrDefault(emptyList()),
            error = result.exceptionOrNull()?.let { "Couldn't search. Check your connection." },
            searched = true,
        )
    }

    fun add(result: BookResult) {
        if (result.key in _adding.value || result.key in savedKeys.value) return
        _adding.update { it + result.key }
        viewModelScope.launch {
            try {
                dao.insert(shelf.bookSearch.entityFor(result, addedAt = System.currentTimeMillis()))
                _message.value = "Added “${result.title}”"
            } finally {
                _adding.update { it - result.key }
            }
        }
    }

    /** Marks a book finished or not, here and on the library book it's paired with. */
    fun setFinished(entry: ListEntry, finished: Boolean) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            dao.setFinished(entry.entity.id, if (finished) now else null)
            entry.book?.let { book ->
                if (finished) shelf.db.books().setFinished(book.id, now)
                else ListMatching.copies(book, shelf.db.books().all()).forEach { shelf.db.books().setFinished(it.id, null) }
            }
            _message.value = if (finished) "Moved to Finished" else "Moved back to your list"
        }
    }

    /** Pairs an entry with a library book, or with none. */
    fun pair(entry: ListEntry, book: BookEntity?) {
        viewModelScope.launch {
            val paired = when {
                book != null -> book.id
                // Nothing to overrule: keep matching by itself, in case the EPUB turns up later.
                ListMatching.automatic(entry.entity, shelf.db.books().all()) == null -> null
                else -> ListMatching.NOT_IN_LIBRARY
            }
            dao.setPairedBook(entry.entity.id, paired)
        }
    }

    fun remove(entry: ReadingListEntity) {
        viewModelScope.launch {
            dao.delete(entry.id)
            entry.coverPath?.let { File(it).delete() }
        }
    }
}
