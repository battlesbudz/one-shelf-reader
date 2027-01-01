package com.oneshelf.reader.core.sources

/**
 * Slice 2 core: book sources (legal free-source search + customizable sources).
 *
 * Pure Kotlin: no Android imports, no network. Fetching is the caller's job;
 * this file only models sources, orders/toggles them, builds search URLs for
 * the named built-in sources we ship, and exports/imports the source list.
 *
 * Hard limits baked into the shape of this API:
 *  - No arbitrary search templates. [searchUrlFor] only knows the built-in
 *    sources below. A custom OPDS catalog's search comes from the catalog's
 *    own `rel="search"` link (see Parsers.kt), never from a user-typed
 *    template. Custom RSS/website sources are browsed as-is.
 *  - Nothing here scrapes a site or bypasses a login/paywall. A WEBSITE
 *    source is just a saved address the user browses in-app with the site's
 *    own search.
 */

enum class SourceKind { BUILTIN, OPDS, RSS, WEBSITE }

data class BookSource(
    val id: String,
    val name: String,
    val kind: SourceKind,
    /** Catalog/feed/site address. For built-ins, the real catalog or API base. */
    val url: String,
    val enabled: Boolean = true,
    /** Display/search order, lowest first. Helpers keep this 0..n-1. */
    val order: Int = 0,
    /** Stable key for built-ins ("gutenberg", "librivox", ...); null for custom. */
    val builtinKey: String? = null,
)

/**
 * One search result from one source.
 *
 * [borrowOnly] means "this is not a direct download": an Open Library loan,
 * an OPDS borrow/buy link, a catalog record. Borrow-only results must never
 * be presented as downloads; [downloadUrl] then points at the borrow/record
 * page instead of a book file. [format] is "EPUB", "PDF", "MP3", "M4B", ...
 * or "" when no book file is on offer (borrow-only, or an RSS page link).
 */
data class SourceResult(
    val title: String,
    val author: String = "",
    val format: String = "",
    val downloadUrl: String = "",
    val sourceName: String = "",
    val borrowOnly: Boolean = false,
    val coverUrl: String? = null,
    val summary: String? = null,
)

/**
 * The built-in legal free sources, in default order.
 *
 * URLs are each service's real catalog/API address:
 *  - Project Gutenberg via the Gutendex JSON API (search: ?search=).
 *  - Standard Ebooks OPDS catalog. Note: Standard Ebooks restricts its OPDS
 *    feeds to Patrons Circle members; the books themselves are free on the
 *    website. The UI must say so plainly if the feed answers 401, never
 *    work around it.
 *  - LibriVox JSON API (search: title=).
 *  - Open Library search JSON. Loans there are borrow-only (see Parsers.kt).
 *  - Wikisource (English) MediaWiki search API.
 *  - Feedbooks public-domain OPDS catalog (now run under Cantook; the
 *    catalog may answer empty — that is the service's state, not an error
 *    to hide).
 *  - Unglue.it OPDS catalog of free/Creative Commons ebooks.
 */
fun defaultBookSources(): List<BookSource> = listOf(
    BookSource(
        id = "builtin-gutenberg", name = "Project Gutenberg", kind = SourceKind.BUILTIN,
        url = "https://gutendex.com/books/", order = 0, builtinKey = "gutenberg",
    ),
    BookSource(
        id = "builtin-standard-ebooks", name = "Standard Ebooks", kind = SourceKind.BUILTIN,
        url = "https://standardebooks.org/feeds/opds", order = 1, builtinKey = "standard-ebooks",
    ),
    BookSource(
        id = "builtin-librivox", name = "LibriVox", kind = SourceKind.BUILTIN,
        url = "https://librivox.org/api/feed/audiobooks/?format=json", order = 2, builtinKey = "librivox",
    ),
    BookSource(
        id = "builtin-open-library", name = "Open Library", kind = SourceKind.BUILTIN,
        url = "https://openlibrary.org/search.json", order = 3, builtinKey = "open-library",
    ),
    BookSource(
        id = "builtin-wikisource", name = "Wikisource", kind = SourceKind.BUILTIN,
        url = "https://en.wikisource.org/w/api.php?action=query&list=search&format=json",
        order = 4, builtinKey = "wikisource",
    ),
    BookSource(
        id = "builtin-feedbooks", name = "Feedbooks", kind = SourceKind.BUILTIN,
        url = "https://catalog.feedbooks.com/catalog/index.atom", order = 5, builtinKey = "feedbooks",
    ),
    BookSource(
        id = "builtin-unglue-it", name = "Unglue.it", kind = SourceKind.BUILTIN,
        url = "https://unglue.it/api/opds/", order = 6, builtinKey = "unglue-it",
    ),
)

/** Sources in display/search order (by [BookSource.order], then name). */
fun List<BookSource>.sortedSources(): List<BookSource> =
    sortedWith(compareBy({ it.order }, { it.name.lowercase() }))

/** Enabled sources in order: exactly what one search box queries. */
fun List<BookSource>.enabledSources(): List<BookSource> =
    sortedSources().filter { it.enabled }

/** Flip one source on/off. Unknown id leaves the list unchanged. */
fun toggleSource(sources: List<BookSource>, id: String): List<BookSource> =
    sources.map { if (it.id == id) it.copy(enabled = !it.enabled) else it }

fun setSourceEnabled(sources: List<BookSource>, id: String, enabled: Boolean): List<BookSource> =
    sources.map { if (it.id == id) it.copy(enabled = enabled) else it }

/**
 * Move one source to [newIndex] in the sorted order (clamped to the list),
 * shifting the others, then renumber `order` to 0..n-1. Unknown id leaves
 * the list unchanged.
 */
fun moveSourceTo(sources: List<BookSource>, id: String, newIndex: Int): List<BookSource> {
    val sorted = sources.sortedSources().toMutableList()
    val from = sorted.indexOfFirst { it.id == id }
    if (from < 0) return sources
    val item = sorted.removeAt(from)
    sorted.add(newIndex.coerceIn(0, sorted.size), item)
    return sorted.mapIndexed { index, source -> source.copy(order = index) }
}

/** Move one source up (delta -1) or down (delta +1) in the sorted order. */
fun moveSource(sources: List<BookSource>, id: String, delta: Int): List<BookSource> {
    val sorted = sources.sortedSources()
    val from = sorted.indexOfFirst { it.id == id }
    if (from < 0) return sources
    return moveSourceTo(sources, id, from + delta)
}

/**
 * Add a source at the end of the order. A source whose id already exists is
 * not added twice; the list comes back unchanged.
 */
fun addSource(sources: List<BookSource>, source: BookSource): List<BookSource> {
    if (sources.any { it.id == source.id }) return sources
    val nextOrder = (sources.maxOfOrNull { it.order } ?: -1) + 1
    return sources + source.copy(order = nextOrder)
}

fun removeSource(sources: List<BookSource>, id: String): List<BookSource> =
    sources.filterNot { it.id == id }
        .sortedSources()
        .mapIndexed { index, source -> source.copy(order = index) }

/**
 * Build a custom source (OPDS catalog, RSS feed, or saved legal website)
 * with a unique id derived from its name. The caller still validates the
 * address and, for OPDS/RSS, test-parses the feed before saving.
 */
fun newCustomSource(
    existing: List<BookSource>,
    name: String,
    kind: SourceKind,
    url: String,
): BookSource {
    require(kind != SourceKind.BUILTIN) { "Custom sources cannot be built-in" }
    val base = name.trim().lowercase()
        .replace(Regex("[^a-z0-9]+"), "-").trim('-')
        .ifEmpty { "source" }
    var id = "custom-$base"
    var suffix = 2
    while (existing.any { it.id == id }) id = "custom-$base-${suffix++}"
    return BookSource(id = id, name = name.trim(), kind = kind, url = url.trim())
}

/**
 * Search URL for a built-in source with a known search endpoint, or null
 * when the source has none here:
 *  - OPDS catalogs (built-in or custom) advertise their own search link in
 *    the feed; use the template from Parsers.kt, not a made-up one.
 *  - RSS and website sources have no search endpoint; they are browsed.
 * This is deliberately not a general template mechanism.
 */
fun searchUrlFor(source: BookSource, query: String): String? {
    val q = percentEncode(query.trim())
    if (q.isEmpty()) return null
    return when (source.builtinKey) {
        "gutenberg" -> "https://gutendex.com/books/?search=$q"
        // LibriVox API searches by title (author= is a separate parameter).
        "librivox" -> "https://librivox.org/api/feed/audiobooks/?format=json&extended=1&title=$q"
        "open-library" -> "https://openlibrary.org/search.json?q=$q&limit=20"
        "wikisource" ->
            "https://en.wikisource.org/w/api.php?action=query&list=search&format=json&srlimit=20&srsearch=$q"
        else -> null
    }
}

/** Percent-encode a query value (UTF-8, space as %20, unreserved kept). */
fun percentEncode(value: String): String {
    val out = StringBuilder()
    for (byte in value.toByteArray(Charsets.UTF_8)) {
        val c = byte.toInt().toChar()
        if (c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '-' || c == '_' || c == '.' || c == '~') {
            out.append(c)
        } else {
            out.append('%').append("%02X".format(byte.toInt() and 0xFF))
        }
    }
    return out.toString()
}

// ---------------------------------------------------------------------------
// Export / import the source list as a JSON file.
// Format: {"version":1,"sources":[{id,name,kind,url,enabled,order,builtinKey}]}
// Import also accepts a bare JSON array of source objects. Entries missing
// an id, name, or url, or with an unknown kind, are skipped; text that is
// not JSON at all throws IllegalArgumentException with a plain message.
// ---------------------------------------------------------------------------

fun exportSourcesJson(sources: List<BookSource>): String {
    val entries = sources.sortedSources().map { source ->
        linkedMapOf<String, Any?>(
            "id" to source.id,
            "name" to source.name,
            "kind" to source.kind.name,
            "url" to source.url,
            "enabled" to source.enabled,
            "order" to source.order,
            "builtinKey" to source.builtinKey,
        )
    }
    return SourcesJson.stringify(linkedMapOf("version" to 1, "sources" to entries))
}

fun importSourcesJson(json: String): List<BookSource> {
    val root = try {
        SourcesJson.parse(json)
    } catch (e: Exception) {
        throw IllegalArgumentException("That file is not a readable source list.", e)
    }
    val entries: List<*> = when (root) {
        is List<*> -> root
        is Map<*, *> -> root["sources"] as? List<*>
            ?: throw IllegalArgumentException("That file is not a readable source list.")
        else -> throw IllegalArgumentException("That file is not a readable source list.")
    }
    val seenIds = mutableSetOf<String>()
    val imported = mutableListOf<BookSource>()
    for (entry in entries) {
        val obj = entry as? Map<*, *> ?: continue
        val id = (obj["id"] as? String)?.trim().orEmpty()
        val name = (obj["name"] as? String)?.trim().orEmpty()
        val url = (obj["url"] as? String)?.trim().orEmpty()
        val kind = (obj["kind"] as? String)?.let { runCatching { SourceKind.valueOf(it) }.getOrNull() }
        if (id.isEmpty() || name.isEmpty() || url.isEmpty() || kind == null) continue
        if (!seenIds.add(id)) continue
        imported += BookSource(
            id = id,
            name = name,
            kind = kind,
            url = url,
            enabled = obj["enabled"] as? Boolean ?: true,
            order = (obj["order"] as? Number)?.toInt() ?: imported.size,
            builtinKey = (obj["builtinKey"] as? String)?.takeIf { it.isNotBlank() },
        )
    }
    return imported.sortedSources()
        .mapIndexed { index, source -> source.copy(order = index) }
}

/**
 * Minimal JSON reader/writer, same pattern as the library store's (which is
 * private to that file). Parses into Map/List/String/Number/Boolean/null.
 * Shared with Parsers.kt in this package.
 */
internal object SourcesJson {
    fun stringify(value: Any?): String = when (value) {
        null -> "null"
        is String -> quote(value)
        is Number, is Boolean -> value.toString()
        is Map<*, *> -> value.entries.joinToString(",", "{", "}") {
            quote(it.key.toString()) + ":" + stringify(it.value)
        }
        is Iterable<*> -> value.joinToString(",", "[", "]") { stringify(it) }
        else -> quote(value.toString())
    }

    private fun quote(s: String): String {
        val out = StringBuilder("\"")
        for (c in s) when (c) {
            '"' -> out.append("\\\"")
            '\\' -> out.append("\\\\")
            '\n' -> out.append("\\n")
            '\r' -> out.append("\\r")
            '\t' -> out.append("\\t")
            else -> if (c.code < 0x20) out.append("\\u%04x".format(c.code)) else out.append(c)
        }
        return out.append('"').toString()
    }

    fun parse(text: String): Any? = Parser(text).parse()

    private class Parser(private val s: String) {
        private var i = 0

        fun parse(): Any? {
            skipWhitespace()
            val value = value()
            skipWhitespace()
            if (i != s.length) error("trailing characters")
            return value
        }

        private fun skipWhitespace() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        private fun value(): Any? {
            skipWhitespace()
            if (i >= s.length) error("unexpected end")
            return when (s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> { expect("true"); true }
                'f' -> { expect("false"); false }
                'n' -> { expect("null"); null }
                else -> number()
            }
        }

        private fun expect(literal: String) {
            if (!s.startsWith(literal, i)) error("bad literal")
            i += literal.length
        }

        private fun obj(): Map<String, Any?> {
            i++ // {
            val map = linkedMapOf<String, Any?>()
            skipWhitespace()
            if (i < s.length && s[i] == '}') { i++; return map }
            while (true) {
                skipWhitespace()
                val key = str()
                skipWhitespace()
                if (i >= s.length || s[i] != ':') error("expected ':'")
                i++
                map[key] = value()
                skipWhitespace()
                if (i >= s.length) error("unterminated object")
                if (s[i] == '}') { i++; return map }
                if (s[i] != ',') error("expected ','")
                i++
            }
        }

        private fun arr(): List<Any?> {
            i++ // [
            val list = mutableListOf<Any?>()
            skipWhitespace()
            if (i < s.length && s[i] == ']') { i++; return list }
            while (true) {
                list += value()
                skipWhitespace()
                if (i >= s.length) error("unterminated array")
                if (s[i] == ']') { i++; return list }
                if (s[i] != ',') error("expected ','")
                i++
            }
        }

        private fun str(): String {
            if (i >= s.length || s[i] != '"') error("expected string")
            i++ // opening quote
            val out = StringBuilder()
            while (i < s.length) {
                val c = s[i++]
                when {
                    c == '"' -> return out.toString()
                    c == '\\' -> {
                        if (i >= s.length) error("bad escape")
                        when (val e = s[i++]) {
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'u' -> {
                                if (i + 4 > s.length) error("bad unicode escape")
                                val code = s.substring(i, i + 4).toIntOrNull(16)
                                    ?: error("bad unicode escape")
                                out.append(code.toChar())
                                i += 4
                            }
                            else -> out.append(e) // \" \\ \/ and anything else, literally
                        }
                    }
                    else -> out.append(c)
                }
            }
            error("unterminated string")
        }

        private fun number(): Number {
            val start = i
            while (i < s.length && s[i] in "-+0123456789.eE") i++
            if (start == i) error("bad value")
            val text = s.substring(start, i)
            return text.toLongOrNull() ?: text.toDoubleOrNull() ?: error("bad number")
        }
    }
}

/**
 * Plain per-source search failure (real-use fix, 2027-01-01): a source
 * that fails must say so by name instead of silently contributing zero
 * results. Empty string means no error.
 */
fun sourceErrorMessage(sourceName: String, status: Int?, error: Throwable?): String =
    when {
        status != null && status in 200..299 -> ""
        status == 401 || status == 403 ->
            "$sourceName needs an account or patron login (answered $status), so it was skipped."
        status == 404 -> "$sourceName found nothing for that search (answered 404)."
        status != null -> "$sourceName answered $status and was skipped."
        error is java.net.SocketTimeoutException ->
            "$sourceName took too long to answer and was skipped."
        error is java.net.UnknownHostException ->
            "$sourceName could not be reached. Check the connection and try again."
        error != null ->
            "$sourceName could not be reached (${error.javaClass.simpleName}) and was skipped."
        else -> ""
    }
