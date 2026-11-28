package app.shelf.data

import java.text.Normalizer

/** Loose title and author matching, shared by the library, the reading list and imports. */
object Titles {
    /** "The Way of Kings: Book One…" → "way of kings", accents and punctuation dropped. */
    fun normalizeTitle(title: String): String {
        val main = title.substringBefore(":").substringBefore(" (")
        return Normalizer.normalize(main, Normalizer.Form.NFD)
            .replace(Regex("\\p{M}"), "")
            .lowercase()
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("^(the|a|an|el|la|los|las) "), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /** True when the two author strings share a surname, or either is missing. */
    fun sameAuthor(a: String?, b: String?): Boolean {
        if (a.isNullOrBlank() || b.isNullOrBlank()) return true
        fun words(s: String) = normalizeTitle(s.replace(",", " ")).split(" ").filter { it.length > 2 }.toSet()
        return words(a).intersect(words(b)).isNotEmpty()
    }

    /** Same book title, allowing one to carry a series or edition suffix the other lacks. */
    fun sameTitle(a: String, b: String): Boolean {
        val x = normalizeTitle(a)
        val y = normalizeTitle(b)
        if (x.isEmpty() || y.isEmpty()) return false
        return x == y || x.startsWith("$y ") || y.startsWith("$x ")
    }
}
