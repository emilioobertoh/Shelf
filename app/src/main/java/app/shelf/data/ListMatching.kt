package app.shelf.data

/**
 * A reading list entry with the library book it stands for, if there is one. [book] can be one
 * whose file is gone, so a book finished here stays finished; [inLibrary] is only one you can open.
 */
data class ListEntry(val entity: ReadingListEntity, val book: BookEntity?) {
    val inLibrary: BookEntity? get() = book?.takeIf { !it.missing }
    /** When it was finished, whether marked on the list or read in Shelf. */
    val finishedAt: Long? get() = entity.finishedAt ?: book?.finishedAt
}

/** Pairs the reading list with the library: by hand when you've chosen a book, else by title and author. */
object ListMatching {
    /** [ReadingListEntity.pairedBookId] when you've said the automatic match is wrong. */
    const val NOT_IN_LIBRARY = 0L

    /** [books] is every book, including those whose file is missing. */
    fun match(list: List<ReadingListEntity>, books: List<BookEntity>): List<ListEntry> {
        val byId = books.associateBy { it.id }
        val byTitle = books.groupBy { Titles.normalizeTitle(it.title) }
        return list.map { entry ->
            val paired = entry.pairedBookId?.let(byId::get)
            val book = when {
                entry.pairedBookId == NOT_IN_LIBRARY -> null
                paired != null && !paired.missing -> paired
                // The paired file is gone: it may be back under another name.
                else -> automatic(entry, byTitle)?.takeIf { paired == null || !it.missing } ?: paired
            }
            ListEntry(entry, book)
        }
    }

    /** The match by title and author alone, ignoring any pairing by hand. */
    fun automatic(entry: ReadingListEntity, books: List<BookEntity>): BookEntity? =
        automatic(entry, books.groupBy { Titles.normalizeTitle(it.title) })

    private fun automatic(entry: ReadingListEntity, byTitle: Map<String, List<BookEntity>>): BookEntity? {
        val found = byTitle[Titles.normalizeTitle(entry.title)].orEmpty().filter { Titles.sameAuthor(entry.authors, it.author) }
        return found.firstOrNull { !it.missing } ?: found.firstOrNull()
    }

    /** Library books for the pairing screen, those most like [entry] first, then by title. */
    fun candidates(entry: ReadingListEntity, books: List<BookEntity>): List<BookEntity> {
        fun words(s: String?) = Titles.normalizeTitle(s.orEmpty().replace(",", " ")).split(" ").filter { it.length > 2 }.toSet()
        val title = words(entry.title)
        val authors = words(entry.authors)
        return books.sortedWith(Alphabetical.byTitle { it.title })
            .sortedByDescending { b -> words(b.title).intersect(title).size + 2 * words(b.author).intersect(authors).size }
    }

    /**
     * True for two rows of the same book, such as one left behind when its file was renamed.
     * Compares whole titles, so volumes that differ only after a colon stay separate books.
     */
    private fun sameBook(a: BookEntity, b: BookEntity) =
        a.id == b.id || (a.title.trim().equals(b.title.trim(), ignoreCase = true) && Titles.sameAuthor(a.author, b.author))

    /** [book] and any other copies of it, including those whose file is gone. */
    fun copies(book: BookEntity, books: List<BookEntity>): List<BookEntity> = books.filter { sameBook(it, book) }

    /** Books finished in a period. One with several copies, or also on the list, counts once. */
    fun finishedBetween(list: List<ReadingListEntity>, books: List<BookEntity>, from: Long, until: Long): Int {
        val period = from until until
        val inLibrary = books.filter { b -> b.finishedAt?.let { it in period } == true }
            .fold(emptyList<BookEntity>()) { counted, b -> if (counted.any { sameBook(it, b) }) counted else counted + b }
            .size
        val onlyOnList = match(list, books).count { e -> e.book?.finishedAt == null && e.entity.finishedAt?.let { it in period } == true }
        return inLibrary + onlyOnList
    }
}
