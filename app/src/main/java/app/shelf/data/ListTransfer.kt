package app.shelf.data

import java.time.Instant
import org.json.JSONArray
import org.json.JSONObject

/** One book read from an imported list, before it's looked up. */
data class ImportItem(
    val title: String,
    val author: String? = null,
    val isbn: String? = null,
    /** Set when the list came from a Shelf backup: the book is already identified. */
    val key: String? = null,
    val year: Int? = null,
    val pages: Int? = null,
    val description: String? = null,
    val addedAt: Long? = null,
    /** Set for a finished book in a Shelf backup. */
    val finishedAt: Long? = null,
) {
    fun label() = when {
        title.isBlank() -> "ISBN $isbn"
        author.isNullOrBlank() -> title
        else -> "$title — $author"
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("title", title)
        author?.let { put("author", it) }
        isbn?.let { put("isbn", it) }
        key?.let { put("key", it) }
        year?.let { put("year", it) }
        pages?.let { put("pages", it) }
        description?.let { put("description", it) }
        addedAt?.let { put("addedAt", it) }
        finishedAt?.let { put("finishedAt", it) }
    }

    companion object {
        fun fromJson(o: JSONObject) = ImportItem(
            title = o.getString("title"),
            author = o.optString("author").ifBlank { null },
            isbn = o.optString("isbn").ifBlank { null },
            key = o.optString("key").ifBlank { null },
            year = o.optInt("year", 0).takeIf { it > 0 },
            pages = o.optInt("pages", 0).takeIf { it > 0 },
            description = o.optString("description").ifBlank { null },
            addedAt = o.optLong("addedAt", 0).takeIf { it > 0 },
            finishedAt = o.optLong("finishedAt", 0).takeIf { it > 0 },
        )
    }
}

/** What a file or shared text turned into. */
data class ParsedList(
    val items: List<ImportItem>,
    /** Ticked-off lines (☑, [x]) left out because they're usually books already read. */
    val skippedChecked: Int,
    /** "Shelf backup", "Google Keep note" or "text list", for the confirmation dialog. */
    val source: String,
)

/**
 * Reading list import and export.
 *
 * Export: a Shelf backup (JSON, every field, re-imports without searching) or plain text,
 * one "Title — Author" per line, which pastes straight into a Keep note or anywhere else.
 *
 * Import takes any of: a Shelf backup, a Google Keep note from Google Takeout (JSON), or
 * plain text, such as a Keep list sent to Shelf from the share sheet.
 */
object ListTransfer {
    const val FORMAT = "shelf-reading-list"

    fun exportJson(entries: List<ReadingListEntity>): String = JSONObject().apply {
        put("format", FORMAT)
        put("version", 1)
        put("exportedAt", Instant.now().toString())
        put("books", JSONArray().apply {
            entries.forEach { e ->
                put(JSONObject().apply {
                    put("title", e.title)
                    e.authors?.let { put("authors", it) }
                    e.isbn?.let { put("isbn", it) }
                    e.year?.let { put("year", it) }
                    e.pages?.let { put("pages", it) }
                    put("key", e.key)
                    e.description?.let { put("description", it) }
                    put("addedAt", Instant.ofEpochMilli(e.addedAt).toString())
                    e.finishedAt?.let { put("finishedAt", Instant.ofEpochMilli(it).toString()) }
                })
            }
        })
    }.toString(2).replace("\\/", "/") // Android's JSON escapes every slash

    fun exportText(entries: List<ReadingListEntity>): String =
        entries.joinToString("\n") { e -> if (e.authors.isNullOrBlank()) e.title else "${e.title} — ${e.authors}" }

    /** Reads any supported format. Throws IllegalArgumentException if nothing usable is in it. */
    fun parse(text: String): ParsedList {
        val trimmed = text.trim().removePrefix("﻿")
        val parsed = if (trimmed.startsWith("{")) parseJson(JSONObject(trimmed)) else parseText(trimmed, "text list")
        val unique = parsed.items.distinctBy {
            it.isbn ?: (Titles.normalizeTitle(it.title) + "|" + (it.author?.let(Titles::normalizeTitle) ?: ""))
        }
        require(unique.isNotEmpty()) { "No books found in this list." }
        return parsed.copy(items = unique)
    }

    private fun parseJson(o: JSONObject): ParsedList {
        if (o.optString("format") == FORMAT) {
            val books = o.getJSONArray("books")
            val items = (0 until books.length()).map { i ->
                val b = books.getJSONObject(i)
                fun time(name: String) = b.optString(name).takeIf { it.isNotBlank() }
                    ?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
                ImportItem(
                    title = b.getString("title"),
                    author = b.optString("authors").ifBlank { null },
                    isbn = b.optString("isbn").ifBlank { null },
                    key = b.optString("key").ifBlank { null },
                    year = b.optInt("year", 0).takeIf { it > 0 },
                    pages = b.optInt("pages", 0).takeIf { it > 0 },
                    description = b.optString("description").ifBlank { null },
                    addedAt = time("addedAt"),
                    finishedAt = time("finishedAt"),
                )
            }
            return ParsedList(items, 0, "Shelf backup")
        }
        // A Google Takeout Keep note: a checklist ("listContent") or a plain note ("textContent").
        o.optJSONArray("listContent")?.let { list ->
            val rows = (0 until list.length()).map { list.getJSONObject(it) }
            val open = rows.filter { !it.optBoolean("isChecked") }.mapNotNull { parseLine(it.optString("text")) }
            return ParsedList(open, rows.count { it.optBoolean("isChecked") }, "Google Keep note")
        }
        o.optString("textContent").takeIf { it.isNotBlank() }?.let { return parseText(it, "Google Keep note") }
        throw IllegalArgumentException("This file isn't a reading list Shelf can read.")
    }

    private fun parseText(text: String, source: String): ParsedList {
        var checked = 0
        val items = text.lines().mapNotNull { raw ->
            if (CHECKED.containsMatchIn(raw)) {
                checked++
                return@mapNotNull null
            }
            parseLine(raw)
        }
        return ParsedList(items, checked, source)
    }

    /** "☐ Sapiens — Yuval Noah Harari", "- Dune by Frank Herbert", "9780307474278"… */
    internal fun parseLine(raw: String): ImportItem? {
        val line = raw.replace(MARKER, "").trim().trim('"', '“', '”', '\'')
        if (line.length < 2 || line.endsWith(":")) return null // blank or a heading like "Books:"
        if (URL.containsMatchIn(line)) return null // a link, not a book
        BookSearch.isbnOf(line)?.let { return ImportItem(title = "", isbn = it) }
        val dash = SEPARATORS.firstNotNullOfOrNull { sep -> line.indexOf(sep).takeIf { it > 0 }?.let { it to sep } }
        val by = Regex("\\s(by|por)\\s", RegexOption.IGNORE_CASE).findAll(line).lastOrNull()
        val (title, author) = when {
            dash != null -> line.substring(0, dash.first) to line.substring(dash.first + dash.second.length)
            by != null -> line.substring(0, by.range.first) to line.substring(by.range.last + 1)
            else -> line to null
        }
        val t = title.trim().trim('"', '“', '”')
        if (t.isEmpty()) return null
        return ImportItem(title = t, author = author?.trim()?.ifBlank { null })
    }

    private val CHECKED = Regex("^\\s*(☑|✅|✓|✔|\\[[xX]])")
    private val MARKER = Regex("^\\s*(☐|□|■|•|·|◦|▪|-|\\*|–|\\[ ?]|\\d{1,3}[.)])\\s*")
    private val URL = Regex("^(https?://|www\\.)\\S+$", RegexOption.IGNORE_CASE)
    private val SEPARATORS = listOf(" — ", " – ", " - ", " | ")
}
