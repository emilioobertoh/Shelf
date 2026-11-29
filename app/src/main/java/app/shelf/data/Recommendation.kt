package app.shelf.data

import android.net.Uri

/**
 * A book recommended from one Shelf to another, carried entirely in a link:
 * https://emilioobertoh.github.io/shelf/r/#k=ol:/works/OL893415W&t=Dune&a=Frank+Herbert&f=Emilio
 *
 * The details sit after "#", which browsers never send to the server, so the site only
 * hosts the page. [key] is the Open Library or Google Books id when the sender has one;
 * without it, the receiving Shelf looks the book up by title, author and ISBN.
 */
data class Recommendation(
    val title: String,
    val author: String? = null,
    val key: String? = null,
    val isbn: String? = null,
    val year: Int? = null,
    val pages: Int? = null,
    /** The sender's name, if they gave one. */
    val from: String? = null,
) {
    fun link(): String {
        val params = Uri.Builder().apply {
            key?.let { appendQueryParameter("k", it) }
            appendQueryParameter("t", title)
            author?.let { appendQueryParameter("a", it) }
            isbn?.let { appendQueryParameter("i", it) }
            year?.let { appendQueryParameter("y", it.toString()) }
            pages?.let { appendQueryParameter("p", it.toString()) }
            from?.let { appendQueryParameter("f", it) }
        }.build().encodedQuery
        return "$PAGE#$params"
    }

    /** The message that goes with the link, readable by someone without Shelf. */
    fun message(): String {
        val book = if (author.isNullOrBlank()) "“$title”" else "“$title” by $author"
        val opening = if (from.isNullOrBlank()) "I recommend $book." else "$from recommends $book."
        return "$opening Add it to your Shelf Want to Read list:\n${link()}"
    }

    companion object {
        const val HOST = "emilioobertoh.github.io"
        const val PATH = "/shelf/r/"
        const val PAGE = "https://$HOST$PATH"

        /** The recommendation in a message that contains its link, if any. */
        fun find(text: String): Recommendation? =
            Regex("""https://${Regex.escape(HOST)}${Regex.escape(PATH)}\S*""").find(text)
                ?.let { parse(Uri.parse(it.value)) }

        /** Reads a recommendation link. The details are after "#", or after "?" when the web page opened Shelf. */
        fun parse(uri: Uri): Recommendation? {
            if (uri.host != HOST || uri.path?.startsWith(PATH.trimEnd('/')) != true) return null
            val raw = uri.encodedFragment?.takeIf { "t=" in it } ?: uri.encodedQuery ?: return null
            val p = Uri.parse("x://h/?$raw") // hierarchical, so getQueryParameter works
            fun get(name: String) = p.getQueryParameter(name)?.trim()?.ifBlank { null }
            val title = get("t") ?: return null
            return Recommendation(
                title = title.take(300),
                author = get("a")?.take(300),
                key = get("k")?.takeIf { it.startsWith("ol:") || it.startsWith("gb:") },
                isbn = get("i")?.let { BookSearch.isbnOf(it) },
                year = get("y")?.toIntOrNull(),
                pages = get("p")?.toIntOrNull(),
                from = get("f")?.take(60),
            )
        }
    }
}
