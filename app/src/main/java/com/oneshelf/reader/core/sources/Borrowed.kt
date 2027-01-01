package com.oneshelf.reader.core.sources

import com.oneshelf.reader.core.Book
import com.oneshelf.reader.core.BookKind
import com.oneshelf.reader.core.ExternalService
import java.net.URI
import java.security.MessageDigest

/**
 * Borrowed-loan shelf entries (A55).
 *
 * A borrow-only Open Library / Internet Archive loan can live on the
 * shelf and read ONLINE inside One Shelf through Archive.org's own
 * reader page, where the owner signs in with their own account.
 * Hard boundary: a loan is never downloaded, converted, decrypted,
 * scraped, or read aloud by extraction. Only https loan pages on
 * archive.org / openlibrary.org are accepted, and direct file
 * downloads (/download/...) are refused here so a loan entry can
 * never quietly become an offline copy.
 */
fun borrowedBook(
    title: String,
    author: String,
    loanUrl: String,
    coverUrl: String?,
    addedAt: Long
): Book? {
    val uri = runCatching { URI(loanUrl.trim()) }.getOrNull() ?: return null
    if (uri.scheme != "https") return null
    val host = uri.host?.lowercase() ?: return null
    if (host != "archive.org" && host != "openlibrary.org" &&
        !host.endsWith(".archive.org") && !host.endsWith(".openlibrary.org")
    ) return null
    val path = uri.path ?: return null
    if (path.startsWith("/download/")) return null
    val cleanTitle = title.trim().ifBlank { return null }
    val digest = MessageDigest.getInstance("SHA-256")
        .digest(loanUrl.trim().toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }.take(12)
    return Book(
        id = "loan-$digest",
        title = cleanTitle,
        author = author.trim(),
        kind = BookKind.EXTERNAL,
        sourceUri = loanUrl.trim(),
        coverPath = coverUrl,
        externalService = ExternalService.ARCHIVE,
        addedAt = addedAt
    )
}

fun isBorrowedLoan(book: Book): Boolean =
    book.kind == BookKind.EXTERNAL &&
        book.externalService == ExternalService.ARCHIVE

/**
 * The page to open for a loan: Archive.org item pages go straight to
 * the BookReader view (borrow/read/sign-in all live there); Open
 * Library work pages open as-is.
 */
fun archiveReaderUrl(loanUrl: String): String {
    val match = Regex("""^https://archive\.org/details/([^/?#]+)/?$""")
        .matchEntire(loanUrl.trim()) ?: return loanUrl
    return "https://archive.org/details/${match.groupValues[1]}/page/n1/mode/1up"
}

/** Fallback file for a public-domain archive EPUB that is missing. */
fun archivePdfFallbackUrl(epubUrl: String): String? {
    val match = Regex(
        """^(https://archive\.org/download/([^/]+)/)\2\.epub$""")
        .matchEntire(epubUrl.trim()) ?: return null
    return "${match.groupValues[1]}${match.groupValues[2]}_text.pdf"
}

/** Archive.org item page, where 14-day loans offer the locked
 *  (LCP) EPUB download for loan-reader apps such as Cantook. */
fun archiveDetailsUrl(loanUrl: String): String {
    val match = Regex("""^https://archive\.org/details/([^/?#]+)(?:/.*)?$""")
        .matchEntire(loanUrl.trim()) ?: return loanUrl
    return "https://archive.org/details/${match.groupValues[1]}"
}
