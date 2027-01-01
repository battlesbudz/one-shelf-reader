package com.oneshelf.reader.core.sources

/**
 * Pure parsers for source responses: OPDS (Atom), RSS, and the JSON APIs of
 * Project Gutenberg (Gutendex), LibriVox, and Open Library.
 *
 * No Android, no network: callers fetch the text and hand it here. Every
 * parser returns an empty result on malformed input instead of throwing —
 * a broken catalog must never crash search.
 *
 * Borrow-only rule, applied everywhere: a result is a direct download only
 * when the response actually offers a book file. Loans (Open Library
 * lending, OPDS borrow links), buy links, and catalog records come back
 * with `borrowOnly = true` and a page URL, never dressed up as downloads.
 */

// ---------------------------------------------------------------------------
// OPDS (Atom)
// ---------------------------------------------------------------------------

/** A parsed OPDS feed: book entries plus catalog navigation the UI needs. */
data class OpdsFeed(
    val title: String = "",
    val results: List<SourceResult> = emptyList(),
    /** The catalog's own OpenSearch template (contains {searchTerms}), if advertised. */
    val searchTemplate: String? = null,
    val nextUrl: String? = null,
)

/**
 * Parse an OPDS Atom feed. [baseUrl] is the address the feed was fetched
 * from, used to resolve relative links. Navigation entries (links to
 * sub-catalogs, no acquisition link) are skipped: only books come back.
 */
fun parseOpds(xml: String, sourceName: String, baseUrl: String = ""): OpdsFeed {
    if (!xml.contains("<feed") && !xml.contains("<entry")) return OpdsFeed()
    val feedHead = xml.substringBefore("<entry")
    val feedTitle = tagText(feedHead, "title") ?: ""
    var searchTemplate: String? = null
    var nextUrl: String? = null
    for (link in linkTags(feedHead)) {
        val rel = link["rel"].orEmpty()
        val href = link["href"].orEmpty()
        if (href.isEmpty()) continue
        when {
            rel == "search" && href.contains("{searchTerms}") ->
                searchTemplate = resolveUrl(baseUrl, href)
            rel == "next" -> nextUrl = resolveUrl(baseUrl, href)
        }
    }
    // Some catalogs put the search link only inside entries; check there too.
    val results = entryBlocks(xml).mapNotNull { entry ->
        if (searchTemplate == null) {
            for (link in linkTags(entry)) {
                val href = link["href"].orEmpty()
                if (link["rel"] == "search" && href.contains("{searchTerms}")) {
                    searchTemplate = resolveUrl(baseUrl, href)
                }
            }
        }
        opdsEntry(entry, sourceName, baseUrl)
    }
    return OpdsFeed(feedTitle, results, searchTemplate, nextUrl)
}

private fun opdsEntry(entry: String, sourceName: String, baseUrl: String): SourceResult? {
    val title = tagText(entry, "title")?.takeIf { it.isNotBlank() } ?: return null
    val authors = Regex("""<author\b[^>]*>(.*?)</author>""", RegexOption.DOT_MATCHES_ALL)
        .findAll(entry)
        .mapNotNull { tagText(it.groupValues[1], "name") }
        .filter { it.isNotBlank() }
        .toList()
    val summary = (tagText(entry, "summary") ?: tagText(entry, "content"))
        ?.let { stripHtml(it) }?.takeIf { it.isNotBlank() }

    val links = linkTags(entry)
    val cover = links.firstOrNull { it["rel"].orEmpty().contains("image") && !it["rel"].orEmpty().contains("thumbnail") }
        ?: links.firstOrNull { it["rel"].orEmpty().contains("thumbnail") }
    val coverUrl = cover?.get("href")?.takeIf { it.isNotEmpty() }?.let { resolveUrl(baseUrl, it) }

    val acquisitions = links.filter { it["rel"].orEmpty().contains("acquisition") }
    if (acquisitions.isEmpty()) return null // navigation entry, not a book

    // Prefer a real book file from an open/generic acquisition link.
    val downloadable = acquisitions
        .filter { link ->
            val rel = link["rel"].orEmpty()
            !rel.contains("/borrow") && !rel.contains("/buy") && !rel.contains("/sample")
        }
        .mapNotNull { link ->
            val format = formatForMime(link["type"].orEmpty())
                ?: formatForExtension(link["href"].orEmpty())
            if (format == null) null else link to format
        }
        .minByOrNull { (_, format) -> formatRank(format) }

    if (downloadable != null) {
        val (link, format) = downloadable
        return SourceResult(
            title = title,
            author = authors.joinToString(", "),
            format = format,
            downloadUrl = resolveUrl(baseUrl, link["href"].orEmpty()),
            sourceName = sourceName,
            borrowOnly = false,
            coverUrl = coverUrl,
            summary = summary,
        )
    }

    // Only borrow/buy/sample on offer: never present it as a download.
    val gated = acquisitions.firstOrNull { it["rel"].orEmpty().contains("/borrow") }
        ?: acquisitions.firstOrNull { it["rel"].orEmpty().contains("/buy") }
        ?: acquisitions.first()
    return SourceResult(
        title = title,
        author = authors.joinToString(", "),
        format = formatForMime(gated["type"].orEmpty()) ?: "",
        downloadUrl = resolveUrl(baseUrl, gated["href"].orEmpty()),
        sourceName = sourceName,
        borrowOnly = true,
        coverUrl = coverUrl,
        summary = summary,
    )
}

/**
 * Fill in a catalog's own advertised search template. This is the OPDS
 * standard mechanism (the catalog publishes the template); it is not a
 * user-made template for an arbitrary site.
 */
fun expandOpdsSearchTemplate(template: String, query: String): String =
    template
        .replace("{searchTerms}", percentEncode(query.trim()))
        .replace(Regex("""\{[a-zA-Z]+:[a-zA-Z]+\??\}"""), "")
        .replace(Regex("""\{[a-zA-Z]+\?\}"""), "")

// ---------------------------------------------------------------------------
// RSS
// ---------------------------------------------------------------------------

/**
 * Parse an RSS 2.0 feed of books (e.g. a catalog's new-releases feed).
 * An item's enclosure is its book file; an item whose link ends in a book
 * extension counts too. Items with neither still come back with format ""
 * and the page link, so the UI can open the page instead of pretending
 * there is a file. Atom feeds are handed to the OPDS parser.
 */
fun parseRss(xml: String, sourceName: String, baseUrl: String = ""): List<SourceResult> {
    if (xml.contains("<feed") && xml.contains("<entry")) {
        return parseOpds(xml, sourceName, baseUrl).results
    }
    return Regex("""<item\b[^>]*>(.*?)</item>""", RegexOption.DOT_MATCHES_ALL)
        .findAll(xml)
        .mapNotNull { match ->
            val item = match.groupValues[1]
            val title = tagText(item, "title")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val author = tagText(item, "dc:creator")
                ?: tagText(item, "itunes:author")
                ?: tagText(item, "author")
                ?: ""
            val summary = tagText(item, "description")
                ?.let { stripHtml(it) }?.takeIf { it.isNotBlank() }
            val enclosure = Regex("""<enclosure\b[^>]*>""").find(item)?.value
                ?.let { parseAttributes(it) }
            val link = tagText(item, "link").orEmpty()
            val enclosureUrl = enclosure?.get("url").orEmpty()
            val downloadUrl: String
            val format: String
            when {
                enclosureUrl.isNotEmpty() -> {
                    downloadUrl = resolveUrl(baseUrl, enclosureUrl)
                    format = formatForMime(enclosure?.get("type").orEmpty())
                        ?: formatForExtension(enclosureUrl) ?: ""
                }
                formatForExtension(link) != null -> {
                    downloadUrl = resolveUrl(baseUrl, link)
                    format = formatForExtension(link)!!
                }
                else -> {
                    downloadUrl = resolveUrl(baseUrl, link)
                    format = ""
                }
            }
            SourceResult(
                title = title,
                author = author,
                format = format,
                downloadUrl = downloadUrl,
                sourceName = sourceName,
                borrowOnly = false,
                coverUrl = null,
                summary = summary,
            )
        }
        .toList()
}

/**
 * Parse whatever a custom OPDS/RSS source answered with (used for the
 * add-source test connection and for search). Returns book results only.
 */
fun parseFeed(text: String, sourceName: String, baseUrl: String = ""): List<SourceResult> = when {
    text.contains("<feed") && text.contains("<entry") -> parseOpds(text, sourceName, baseUrl).results
    text.contains("<rss") || text.contains("<item") -> parseRss(text, sourceName, baseUrl)
    else -> emptyList()
}

// ---------------------------------------------------------------------------
// Project Gutenberg (Gutendex JSON)
// ---------------------------------------------------------------------------

/**
 * Parse a Gutendex search response. Gutenberg books are public domain, so
 * results are direct downloads; entries offering no book file we can shelve
 * (EPUB/PDF/MP3/M4B/TXT) are skipped. Author names arrive as "Austen, Jane"
 * and are flipped to "Jane Austen".
 */
fun parseGutendex(json: String, sourceName: String = "Project Gutenberg"): List<SourceResult> {
    val root = parseJsonObject(json) ?: return emptyList()
    return jsonList(root["results"]).mapNotNull { entry ->
        val book = entry as? Map<*, *> ?: return@mapNotNull null
        val title = jsonString(book["title"])?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val authors = jsonList(book["authors"]).mapNotNull { author ->
            jsonString((author as? Map<*, *>)?.get("name"))?.let { flipAuthorName(it) }
        }
        val formats = book["formats"] as? Map<*, *> ?: emptyMap<Any?, Any?>()
        val coverUrl = jsonString(formats["image/jpeg"])
        val candidates = formats.entries.mapNotNull { (mime, url) ->
            val format = formatForMime(mime.toString()) ?: return@mapNotNull null
            val href = jsonString(url) ?: return@mapNotNull null
            if (href.endsWith(".zip")) null else format to href
        }
        val (format, downloadUrl) = candidates.minByOrNull { formatRank(it.first) }
            ?: return@mapNotNull null
        val summary = jsonList(book["summaries"]).firstOrNull()
            ?.let { jsonString(it) }?.takeIf { it.isNotBlank() }
        SourceResult(
            title = title,
            author = authors.joinToString(", "),
            format = format,
            downloadUrl = downloadUrl,
            sourceName = sourceName,
            borrowOnly = false,
            coverUrl = coverUrl,
            summary = summary,
        )
    }
}

// ---------------------------------------------------------------------------
// LibriVox (JSON)
// ---------------------------------------------------------------------------

/**
 * Parse a LibriVox API response. LibriVox audiobooks are public domain.
 * The download is the book's zip of MP3 chapters ([SourceResult.format]
 * "MP3"); unpacking it into the shelf is the importer's job. When no zip
 * is listed, the LibriVox book page is used and format is "".
 */
fun parseLibriVox(json: String, sourceName: String = "LibriVox"): List<SourceResult> {
    val root = parseJsonObject(json) ?: return emptyList()
    return jsonList(root["books"]).mapNotNull { entry ->
        val book = entry as? Map<*, *> ?: return@mapNotNull null
        val title = jsonString(book["title"])?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val authors = jsonList(book["authors"]).mapNotNull { author ->
            val a = author as? Map<*, *> ?: return@mapNotNull null
            listOfNotNull(jsonString(a["first_name"]), jsonString(a["last_name"]))
                .joinToString(" ").takeIf { it.isNotBlank() }
        }
        val zipUrl = jsonString(book["url_zip_file"])?.takeIf { it.isNotBlank() }
        val pageUrl = jsonString(book["url_librivox"])?.takeIf { it.isNotBlank() }
        val summary = jsonString(book["description"])
            ?.let { stripHtml(it) }?.takeIf { it.isNotBlank() }
        SourceResult(
            title = title,
            author = authors.joinToString(", "),
            format = if (zipUrl != null) "MP3" else "",
            downloadUrl = zipUrl ?: pageUrl ?: "",
            sourceName = sourceName,
            borrowOnly = false,
            coverUrl = jsonString(book["coverart_jpg"]) ?: jsonString(book["coverart_thumbnail"]),
            summary = summary,
        )
    }
}

// ---------------------------------------------------------------------------
// Open Library (search JSON)
// ---------------------------------------------------------------------------

/**
 * Parse an Open Library search response, with borrow-only labelling:
 *  - `ebook_access = "public"` with an Internet Archive id is a public
 *    domain download: the archive EPUB first, generated text PDF only
 *    as a download fallback (A56).
 *  - `"borrowable"`, `"printdisabled"`, or a lending edition is a loan:
 *    borrowOnly, linking to the Open Library work page.
 *  - An archive id with unknown access is treated as borrow-only too:
 *    unknown is never presented as a download.
 *  - Records with no ebook at all are skipped; there is nothing to shelve
 *    or borrow.
 */
fun parseOpenLibrary(json: String, sourceName: String = "Open Library"): List<SourceResult> {
    val root = parseJsonObject(json) ?: return emptyList()
    return jsonList(root["docs"]).mapNotNull { entry ->
        val doc = entry as? Map<*, *> ?: return@mapNotNull null
        val rawTitle = jsonString(doc["title"])?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val subtitle = jsonString(doc["subtitle"])?.takeIf { it.isNotBlank() }
        val title = if (subtitle != null && !rawTitle.contains(subtitle)) "$rawTitle: $subtitle" else rawTitle
        val authors = jsonList(doc["author_name"]).mapNotNull { jsonString(it) }
        val coverId = (doc["cover_i"] as? Number)?.toLong()
        val coverUrl = coverId?.let { "https://covers.openlibrary.org/b/id/$it-M.jpg" }
        val summary = when (val first = doc["first_sentence"]) {
            is String -> first
            is List<*> -> first.firstOrNull()?.let { jsonString(it) }
            else -> null
        }?.takeIf { it.isNotBlank() }
        val iaId = jsonList(doc["ia"]).firstOrNull()?.let { jsonString(it) }
            ?.takeIf { it.isNotBlank() }
        val lendingId = jsonString(doc["lending_identifier_s"])?.takeIf { it.isNotBlank() }
            ?: jsonString(doc["lending_edition_s"])?.takeIf { it.isNotBlank() }
        val access = jsonString(doc["ebook_access"])?.lowercase()
        val workKey = jsonString(doc["key"])?.takeIf { it.startsWith("/") }
        // Loans land on the Archive.org loan page itself, where the
        // owner borrows/reads online; the work page is the fallback.
        val workUrl = (lendingId ?: iaId)?.let { "https://archive.org/details/$it" }
            ?: workKey?.let { "https://openlibrary.org$it" }
            ?: "https://openlibrary.org"

        fun result(format: String, url: String, borrowOnly: Boolean) = SourceResult(
            title = title,
            author = authors.joinToString(", "),
            format = format,
            downloadUrl = url,
            sourceName = sourceName,
            borrowOnly = borrowOnly,
            coverUrl = coverUrl,
            summary = summary,
        )

        when {
            access == "public" && iaId != null ->
                result("EPUB", "https://archive.org/download/$iaId/$iaId.epub", borrowOnly = false)
            access == "borrowable" || access == "printdisabled" || lendingId != null ->
                result("", workUrl, borrowOnly = true)
            iaId != null ->
                result("", workUrl, borrowOnly = true)
            else -> null // no ebook on offer; nothing to shelve or borrow
        }
    }
}

// ---------------------------------------------------------------------------
// Shared helpers
// ---------------------------------------------------------------------------

private fun entryBlocks(xml: String): List<String> =
    Regex("""<entry\b[^>]*>(.*?)</entry>""", RegexOption.DOT_MATCHES_ALL)
        .findAll(xml).map { it.groupValues[1] }.toList()

/** Text of the first <tag>...</tag> in [block], entities decoded, or null. */
private fun tagText(block: String, tag: String): String? {
    val match = Regex(
        """<${Regex.escape(tag)}(?:\s[^>]*)?>(.*?)</${Regex.escape(tag)}>""",
        RegexOption.DOT_MATCHES_ALL,
    ).find(block) ?: return null
    return decodeXmlText(match.groupValues[1]).trim().takeIf { it.isNotEmpty() }
}

private fun linkTags(block: String): List<Map<String, String>> =
    Regex("""<link\b[^>]*?/?>""").findAll(block).map { parseAttributes(it.value) }.toList()

private fun parseAttributes(tag: String): Map<String, String> =
    Regex("""([\w:.-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""").findAll(tag)
        .associate { it.groupValues[1].lowercase() to decodeXmlText(it.groupValues[2].ifEmpty { it.groupValues[3] }) }

private fun decodeXmlText(text: String): String {
    var out = text
    out = Regex("""<!\[CDATA\[(.*?)]]>""", RegexOption.DOT_MATCHES_ALL)
        .replace(out) { it.groupValues[1] }
    out = Regex("""&#x([0-9a-fA-F]+);""").replace(out) {
        it.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: it.value
    }
    out = Regex("""&#(\d+);""").replace(out) {
        it.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: it.value
    }
    return out
        .replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&apos;", "'")
        .replace("&amp;", "&")
}

/** Drop HTML tags and collapse whitespace (descriptions, summaries). */
private fun stripHtml(text: String): String =
    decodeXmlText(text)
        .replace(Regex("""<[^>]+>"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()

/** Resolve a possibly-relative href against the feed's own address. */
private fun resolveUrl(baseUrl: String, href: String): String {
    val trimmed = href.trim()
    if (trimmed.isEmpty() || baseUrl.isBlank()) return trimmed
    if (trimmed.contains("://") || trimmed.startsWith("data:")) return trimmed
    val scheme = baseUrl.substringBefore("://", "https")
    if (trimmed.startsWith("//")) return "$scheme:$trimmed"
    val host = baseUrl.substringAfter("://").substringBefore("/")
    if (host.isEmpty()) return trimmed
    if (trimmed.startsWith("/")) return "$scheme://$host$trimmed"
    val basePath = baseUrl.substringAfter("://").substringAfter("/", "")
        .substringBefore("?").substringBefore("#")
    val directory = basePath.substringBeforeLast("/", "")
    return if (directory.isEmpty()) "$scheme://$host/$trimmed"
    else "$scheme://$host/$directory/$trimmed"
}

private fun formatForMime(mime: String): String? {
    val type = mime.lowercase().substringBefore(";").trim()
    return when (type) {
        "application/epub+zip" -> "EPUB"
        "application/pdf" -> "PDF"
        "audio/mpeg", "audio/mp3" -> "MP3"
        "audio/mp4", "audio/x-m4b", "audio/m4b" -> "M4B"
        "application/x-mobipocket-ebook" -> "MOBI"
        "text/plain" -> "TXT"
        else -> null
    }
}

private fun formatForExtension(url: String): String? {
    val path = url.substringBefore("?").substringBefore("#").lowercase()
    return when {
        path.endsWith(".epub") -> "EPUB"
        path.endsWith(".pdf") -> "PDF"
        path.endsWith(".mp3") -> "MP3"
        path.endsWith(".m4b") -> "M4B"
        path.endsWith(".mobi") -> "MOBI"
        path.endsWith(".txt") -> "TXT"
        else -> null
    }
}

/** Shelf preference when several files are offered: EPUB first, TXT last. */
private fun formatRank(format: String): Int = when (format) {
    "EPUB" -> 0
    "PDF" -> 1
    "M4B" -> 2
    "MP3" -> 3
    "MOBI" -> 4
    "TXT" -> 5
    else -> 6
}

/** "Austen, Jane" -> "Jane Austen"; names without a comma pass through. */
private fun flipAuthorName(name: String): String {
    val parts = name.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    return if (parts.size == 2) "${parts[1]} ${parts[0]}" else name.trim()
}

private fun parseJsonObject(json: String): Map<*, *>? =
    try {
        SourcesJson.parse(json) as? Map<*, *>
    } catch (_: Exception) {
        null
    }

private fun jsonList(value: Any?): List<*> = value as? List<*> ?: emptyList<Any?>()

private fun jsonString(value: Any?): String? =
    (value as? String)?.trim()?.takeIf { it.isNotEmpty() }
