package com.oneshelf.reader.core.follows

import com.oneshelf.reader.core.Book
import com.oneshelf.reader.core.BookKind
import com.oneshelf.reader.core.Chapter

/**
 * Slice 3 core: followed web serials (Royal Road) and a YouTube shelf.
 *
 * Pure Kotlin: no Android, no network, no file I/O. Callers fetch the RSS
 * feed themselves and hand the XML text to [RoyalRoad.parseRss]; callers open
 * chapter links / the official YouTube player themselves.
 *
 * Hard limits baked into this design:
 * - Royal Road is metadata-only here. The RSS parser reads story title,
 *   author, cover and chapter title/link/guid/date. Chapter body text that a
 *   feed may carry in an item description is deliberately never read or
 *   stored, so nothing here can become an offline chapter download. Reading
 *   a chapter means opening its Royal Road link online.
 * - YouTube is link-only here. This file parses ids, builds thumbnail /
 *   watch / official-embed URLs and saves a resume timestamp. There is no
 *   downloading, no audio extraction and no background/hidden playback.
 */

// ---------------------------------------------------------------------------
// Royal Road
// ---------------------------------------------------------------------------

/** One chapter entry from a Royal Road syndication feed. Metadata only. */
data class RoyalRoadChapter(
    val title: String,
    val link: String,
    /** Stable identity for read/new tracking; falls back to [link]. */
    val guid: String,
    val pubDateRaw: String = "",
    val pubDateEpochMs: Long? = null,
)

/** Parsed syndication feed: story metadata plus chapter metadata. */
data class RoyalRoadFeed(
    val fictionId: String? = null,
    val title: String = "",
    val author: String = "",
    val link: String = "",
    val description: String = "",
    val coverUrl: String? = null,
    /** Chapters in feed order (feeds normally list newest first). */
    val chapters: List<RoyalRoadChapter> = emptyList(),
)

/** Result of folding a freshly fetched feed into a followed story. */
data class FollowMergeResult(
    val story: FollowedStory,
    /** Chapters present in the new feed that were not known before. */
    val newChapters: List<RoyalRoadChapter>,
) {
    val hasNewChapters: Boolean get() = newChapters.isNotEmpty()
}

/**
 * A followed story on the shelf.
 *
 * [readGuids] is what the reader has opened/marked read. [newGuids] is the
 * badge set: chapters discovered by a feed check after the initial follow,
 * until opened or marked read. The initial follow badges nothing, so adding
 * a 500-chapter story does not light up as 500 "new" chapters; those are
 * simply unread. [savedPlaceGuid] is the chapter to resume at.
 */
data class FollowedStory(
    val fictionId: String,
    val title: String = "",
    val author: String = "",
    val coverUrl: String? = null,
    val chapters: List<RoyalRoadChapter> = emptyList(),
    val readGuids: Set<String> = emptySet(),
    val newGuids: Set<String> = emptySet(),
    val savedPlaceGuid: String? = null,
    val addedAtEpochMs: Long = 0,
    val lastCheckedAtEpochMs: Long = 0,
) {
    val storyUrl: String get() = RoyalRoad.storyUrl(fictionId) ?: ""
    val syndicationUrl: String get() = RoyalRoad.syndicationUrl(fictionId) ?: ""

    /** Chapters oldest-first, for reading order. */
    fun chaptersInReadingOrder(): List<RoyalRoadChapter> =
        RoyalRoad.readingOrder(chapters)

    val unreadChapters: List<RoyalRoadChapter>
        get() = chapters.filter { it.guid !in readGuids }
    val unreadCount: Int get() = unreadChapters.size

    /** Badge count: chapters found after following, not yet opened/read. */
    val newChapterCount: Int
        get() = chapters.count { it.guid in newGuids && it.guid !in readGuids }
    val hasNewChapters: Boolean get() = newChapterCount > 0

    fun isRead(guid: String): Boolean = guid in readGuids
    fun isNew(guid: String): Boolean = guid in newGuids && guid !in readGuids

    fun chapter(guid: String?): RoyalRoadChapter? =
        if (guid == null) null else chapters.firstOrNull { it.guid == guid }

    /** Saved place if it still exists, else first unread, else last chapter. */
    fun resumeChapter(): RoyalRoadChapter? =
        chapter(savedPlaceGuid)
            ?: chaptersInReadingOrder().firstOrNull { it.guid !in readGuids }
            ?: chaptersInReadingOrder().lastOrNull()

    /** First unread chapter in reading order, or null when caught up. */
    fun nextUnreadChapter(): RoyalRoadChapter? =
        chaptersInReadingOrder().firstOrNull { it.guid !in readGuids }

    /** Opening a chapter marks it read, clears its badge and saves place. */
    fun openChapter(guid: String): FollowedStory =
        if (chapter(guid) == null) this
        else copy(
            readGuids = readGuids + guid,
            newGuids = newGuids - guid,
            savedPlaceGuid = guid,
        )

    /** Mark read without moving the saved place. */
    fun markRead(guid: String): FollowedStory =
        if (chapter(guid) == null) this
        else copy(readGuids = readGuids + guid, newGuids = newGuids - guid)

    fun markUnread(guid: String): FollowedStory =
        if (chapter(guid) == null) this else copy(readGuids = readGuids - guid)

    fun markAllRead(): FollowedStory =
        copy(readGuids = chapters.map { it.guid }.toSet(), newGuids = emptySet())

    /** Save place without changing read state; null clears it. */
    fun savePlace(guid: String?): FollowedStory = when {
        guid == null -> copy(savedPlaceGuid = null)
        chapter(guid) == null -> this
        else -> copy(savedPlaceGuid = guid)
    }

    /**
     * Fold a freshly fetched feed in. New chapters are those whose guid was
     * not among the previously known chapters. An empty chapter list is
     * treated as a bad fetch and keeps the known chapters. Read/new/saved
     * state is pruned to chapters that still exist.
     */
    fun mergeFeed(feed: RoyalRoadFeed, checkedAtEpochMs: Long = 0): FollowMergeResult {
        val fresh = if (feed.chapters.isEmpty()) chapters else feed.chapters
        val newChapters = RoyalRoad.detectNewChapters(
            knownGuids = chapters.map { it.guid }.toSet(),
            feedChapters = fresh,
        )
        val liveGuids = fresh.map { it.guid }.toSet()
        val merged = copy(
            title = feed.title.ifBlank { title },
            author = feed.author.ifBlank { author },
            coverUrl = feed.coverUrl ?: coverUrl,
            chapters = fresh,
            readGuids = readGuids intersect liveGuids,
            newGuids = ((newGuids intersect liveGuids) + newChapters.map { it.guid }) - readGuids,
            savedPlaceGuid = savedPlaceGuid?.takeIf { it in liveGuids },
            lastCheckedAtEpochMs = checkedAtEpochMs,
        )
        return FollowMergeResult(merged, newChapters)
    }

    /**
     * Shelf entry for the existing library model. Chapter entries carry the
     * title only (empty text): reading happens online in Royal Road.
     * [Book.coverPath] holds the remote cover URL for the UI to load/cache.
     */
    fun toBook(): Book = Book(
        id = "royalroad:$fictionId",
        title = title.ifBlank { "Royal Road story $fictionId" },
        author = author,
        kind = BookKind.EXTERNAL,
        sourceUri = storyUrl,
        coverPath = coverUrl,
        chapters = chaptersInReadingOrder().map { Chapter(title = it.title) },
        addedAt = addedAtEpochMs,
    )

    companion object {
        /** First follow: everything in the feed is known, nothing is "new". */
        fun fromFeed(fictionId: String, feed: RoyalRoadFeed, addedAtEpochMs: Long = 0): FollowedStory =
            FollowedStory(
                fictionId = fictionId,
                title = feed.title,
                author = feed.author,
                coverUrl = feed.coverUrl,
                chapters = feed.chapters,
                addedAtEpochMs = addedAtEpochMs,
                lastCheckedAtEpochMs = addedAtEpochMs,
            )
    }
}

object RoyalRoad {
    private val fictionIdPattern = Regex("""^[1-9]\d*$""")

    // royalroad.com/fiction/<id>[/slug[/chapter/...]] and
    // royalroad.com/fiction/syndication/<id>, on the bare or www host only.
    private val fictionUrlPattern = Regex(
        """(?i)^https?://(?:www\.)?royalroad\.com/fiction/(?:syndication/)?(\d+)(?:[/?#].*)?$"""
    )

    fun isValidFictionId(id: String?): Boolean =
        id != null && fictionIdPattern.matches(id)

    /**
     * Fiction id from a story/chapter/syndication URL, or from shared text
     * containing one. Null for other hosts (including lookalike hosts),
     * non-numeric ids and text with no Royal Road fiction link.
     */
    fun fictionIdFromUrl(input: String?): String? {
        val text = input?.trim().orEmpty()
        if (text.isEmpty()) return null
        fictionUrlPattern.matchEntire(text)?.let { return validId(it.groupValues[1]) }
        // Shared/pasted text: find the first Royal Road URL inside it.
        for (candidate in urlCandidatesIn(text)) {
            fictionUrlPattern.matchEntire(candidate)?.let { return validId(it.groupValues[1]) }
        }
        return null
    }

    private fun validId(id: String): String? = id.takeIf { isValidFictionId(it) }

    /** RSS syndication feed URL for a fiction id, or null if id is invalid. */
    fun syndicationUrl(fictionId: String): String? =
        if (isValidFictionId(fictionId))
            "https://www.royalroad.com/fiction/syndication/$fictionId"
        else null

    /** Canonical story page URL (opens in Royal Road), or null if invalid. */
    fun storyUrl(fictionId: String): String? =
        if (isValidFictionId(fictionId))
            "https://www.royalroad.com/fiction/$fictionId"
        else null

    /**
     * Chapters in [feedChapters] whose guid is not in [knownGuids],
     * in feed order, de-duplicated by guid.
     */
    fun detectNewChapters(
        knownGuids: Set<String>,
        feedChapters: List<RoyalRoadChapter>,
    ): List<RoyalRoadChapter> =
        feedChapters.filter { it.guid !in knownGuids }.distinctBy { it.guid }

    fun detectNewChapters(
        knownChapters: List<RoyalRoadChapter>,
        feed: RoyalRoadFeed,
    ): List<RoyalRoadChapter> =
        detectNewChapters(knownChapters.map { it.guid }.toSet(), feed.chapters)

    /**
     * Oldest-first order. Uses pubDate when every chapter has one; otherwise
     * assumes feed order is newest-first and reverses it.
     */
    fun readingOrder(chapters: List<RoyalRoadChapter>): List<RoyalRoadChapter> =
        if (chapters.isNotEmpty() && chapters.all { it.pubDateEpochMs != null })
            chapters.sortedBy { it.pubDateEpochMs }
        else chapters.reversed()

    /**
     * Parse a syndication RSS document. Returns null when the text is not
     * RSS-like at all. Item descriptions (chapter bodies) are never read.
     */
    fun parseRss(xml: String?): RoyalRoadFeed? {
        val text = xml?.trim().orEmpty()
        if (text.isEmpty()) return null
        val lower = text.lowercase()
        if ("<rss" !in lower && "<channel" !in lower && "<item" !in lower) return null

        // Channel metadata lives before the first item; searching only there
        // keeps an item's title/author from being mistaken for the story's.
        val firstItem = lower.indexOf("<item")
        val header = if (firstItem >= 0) text.substring(0, firstItem) else text

        val link = tagText(header, "link")
        val chapters = tagBlocks(text, "item").mapNotNull { item ->
            val title = tagText(item, "title")
            val itemLink = tagText(item, "link")
            if (title.isBlank() && itemLink.isBlank()) return@mapNotNull null
            val guid = tagText(item, "guid").ifBlank { itemLink.ifBlank { title } }
            val pubDateRaw = tagText(item, "pubDate")
                .ifBlank { tagText(item, "dc:date") }
            RoyalRoadChapter(
                title = title,
                link = itemLink,
                guid = guid,
                pubDateRaw = pubDateRaw,
                pubDateEpochMs = parseFeedDateEpochMs(pubDateRaw),
            )
        }.distinctBy { it.guid }

        return RoyalRoadFeed(
            fictionId = fictionIdFromUrl(link),
            title = tagText(header, "title"),
            author = authorFromHeader(header),
            link = link,
            description = tagText(header, "description"),
            coverUrl = coverUrlFromHeader(header),
            chapters = chapters,
        )
    }

    private fun authorFromHeader(header: String): String {
        for (tag in listOf("dc:creator", "itunes:author", "author", "managingEditor")) {
            val raw = tagText(header, tag)
            if (raw.isBlank()) continue
            // managingEditor is often "mail@example.com (Author Name)".
            val parenthesised = Regex("""\(([^)]+)\)""").find(raw)?.groupValues?.get(1)?.trim()
            if (!parenthesised.isNullOrBlank()) return parenthesised
            if ("@" in raw && " " !in raw) continue // bare email is not a name
            return raw
        }
        return ""
    }

    private fun coverUrlFromHeader(header: String): String? {
        tagBlocks(header, "image").firstOrNull()?.let { image ->
            tagText(image, "url").takeIf { it.isNotBlank() }?.let { return it }
        }
        attributeValue(header, "itunes:image", "href")?.let { return it }
        attributeValue(header, "media:thumbnail", "url")?.let { return it }
        return null
    }
}

// ---------------------------------------------------------------------------
// YouTube
// ---------------------------------------------------------------------------

enum class YouTubeThumbnailQuality(val fileName: String) {
    DEFAULT("default.jpg"),
    MEDIUM("mqdefault.jpg"),
    HIGH("hqdefault.jpg"),
    STANDARD("sddefault.jpg"),
    MAX_RES("maxresdefault.jpg"),
}

/** A parsed YouTube link: which video, and where it asked to start. */
data class YouTubeLink(val videoId: String, val startSeconds: Long = 0)

/**
 * Saved resume place for one video. [positionSeconds] is clamped to >= 0 and,
 * when [durationSeconds] is known, to the duration. A place at/near the end
 * counts as finished and resumes from 0.
 */
data class YouTubeSavedPlace(
    val videoId: String,
    val positionSeconds: Long = 0,
    val durationSeconds: Long? = null,
    val updatedAtEpochMs: Long = 0,
) {
    val isFinished: Boolean
        get() {
            val duration = durationSeconds ?: return false
            return duration > 0 &&
                (positionSeconds >= duration || duration - positionSeconds <= FINISHED_WITHIN_SECONDS)
        }

    /** Where playback should resume: the saved place, or 0 if finished. */
    val resumeSeconds: Long
        get() = if (isFinished) 0 else positionSeconds.coerceAtLeast(0)

    /** Compact persistence form: `videoId|position|durationOrEmpty|updatedAt`. */
    fun encode(): String =
        "$videoId|${positionSeconds.coerceAtLeast(0)}|${durationSeconds ?: ""}|$updatedAtEpochMs"

    companion object {
        const val FINISHED_WITHIN_SECONDS: Long = 10

        /** Sanitising factory: clamps position into [0, duration]. */
        fun of(
            videoId: String,
            positionSeconds: Long,
            durationSeconds: Long? = null,
            updatedAtEpochMs: Long = 0,
        ): YouTubeSavedPlace? {
            if (!YouTube.isValidVideoId(videoId)) return null
            val duration = durationSeconds?.takeIf { it > 0 }
            val position = positionSeconds.coerceAtLeast(0)
                .let { if (duration != null) it.coerceAtMost(duration) else it }
            return YouTubeSavedPlace(videoId, position, duration, updatedAtEpochMs)
        }

        fun decode(encoded: String?): YouTubeSavedPlace? {
            val parts = encoded?.trim()?.split("|") ?: return null
            if (parts.size != 4) return null
            val position = parts[1].toLongOrNull() ?: return null
            val duration = if (parts[2].isEmpty()) null else parts[2].toLongOrNull() ?: return null
            val updatedAt = parts[3].toLongOrNull() ?: return null
            return of(parts[0], position, duration, updatedAt)
        }
    }
}

/** A YouTube video on the shelf, with its saved timestamp. */
data class YouTubeEntry(
    val videoId: String,
    val title: String = "",
    val savedPlace: YouTubeSavedPlace? = null,
    val addedAtEpochMs: Long = 0,
) {
    val thumbnailUrl: String get() = YouTube.thumbnailUrl(videoId) ?: ""
    val watchUrl: String get() = YouTube.watchUrl(videoId, resumeSeconds) ?: ""
    val resumeSeconds: Long get() = savedPlace?.resumeSeconds ?: 0

    /** Official-player embed URL resuming at the saved place. */
    fun embedUrl(autoplay: Boolean = false): String =
        YouTube.embedUrl(videoId, resumeSeconds, autoplay) ?: ""

    /** Save a new timestamp (e.g. when the player pauses or closes). */
    fun withTimestamp(
        positionSeconds: Long,
        durationSeconds: Long? = savedPlace?.durationSeconds,
        updatedAtEpochMs: Long = 0,
    ): YouTubeEntry =
        copy(savedPlace = YouTubeSavedPlace.of(videoId, positionSeconds, durationSeconds, updatedAtEpochMs))

    fun clearTimestamp(): YouTubeEntry = copy(savedPlace = null)

    /** Shelf entry for the existing library model (online playback only). */
    fun toBook(): Book = Book(
        id = "youtube:$videoId",
        title = title.ifBlank { "YouTube video $videoId" },
        author = "",
        kind = BookKind.EXTERNAL,
        sourceUri = YouTube.watchUrl(videoId) ?: "",
        coverPath = YouTube.thumbnailUrl(videoId),
        durationMs = (savedPlace?.durationSeconds ?: 0) * 1000,
        addedAt = addedAtEpochMs,
    )

    companion object {
        /** Entry from a pasted/shared link, keeping any start time in it. */
        fun fromLink(input: String?, title: String = "", addedAtEpochMs: Long = 0): YouTubeEntry? {
            val link = YouTube.parseLink(input) ?: return null
            return YouTubeEntry(
                videoId = link.videoId,
                title = title,
                savedPlace = if (link.startSeconds > 0)
                    YouTubeSavedPlace.of(link.videoId, link.startSeconds, updatedAtEpochMs = addedAtEpochMs)
                else null,
                addedAtEpochMs = addedAtEpochMs,
            )
        }
    }
}

object YouTube {
    private val videoIdPattern = Regex("""^[A-Za-z0-9_-]{11}$""")

    // Hosts that may carry a video link. Exact match only, so lookalike
    // hosts (youtube.com.evil.example, notyoutube.com) never match.
    private val watchHosts = setOf(
        "youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com",
        "youtube-nocookie.com", "www.youtube-nocookie.com",
    )
    private val shortHosts = setOf("youtu.be", "www.youtu.be")

    fun isValidVideoId(id: String?): Boolean =
        id != null && videoIdPattern.matches(id)

    /**
     * Parse a YouTube link (or shared text containing one, or a bare video
     * id). Handles watch, youtu.be, shorts, live, embed and /v/ forms, plus
     * t=/start= start times. Null for playlists/channels/search pages,
     * other hosts and malformed ids.
     */
    fun parseLink(input: String?): YouTubeLink? {
        val text = input?.trim().orEmpty()
        if (text.isEmpty()) return null
        if (isValidVideoId(text)) return YouTubeLink(text)
        parseSingleUrl(text)?.let { return it }
        for (candidate in urlCandidatesIn(text)) {
            parseSingleUrl(candidate)?.let { return it }
        }
        return null
    }

    fun videoIdFromUrl(input: String?): String? = parseLink(input)?.videoId

    private fun parseSingleUrl(url: String): YouTubeLink? {
        val match = Regex("""(?i)^https?://([^/?#]+)(/[^?#]*)?(?:\?([^#]*))?(?:#(.*))?$""")
            .matchEntire(url.trim()) ?: return null
        val host = match.groupValues[1].lowercase().substringBefore(":")
        val path = match.groupValues[2]
        val query = parseQuery(match.groupValues[3])
        val fragment = match.groupValues[4]

        val id: String? = when {
            host in shortHosts ->
                path.trim('/').substringBefore('/').takeIf { it.isNotEmpty() }
            host in watchHosts -> when {
                path.trimEnd('/') == "/watch" -> query["v"]
                path.startsWith("/shorts/") -> path.removePrefix("/shorts/").substringBefore('/')
                path.startsWith("/live/") -> path.removePrefix("/live/").substringBefore('/')
                path.startsWith("/embed/") -> path.removePrefix("/embed/").substringBefore('/')
                path.startsWith("/v/") -> path.removePrefix("/v/").substringBefore('/')
                else -> null
            }
            else -> null
        }
        if (!isValidVideoId(id)) return null

        val start = parseTimestamp(query["t"])
            ?: parseTimestamp(query["start"])
            ?: parseTimestamp(parseQuery(fragment)["t"])
            ?: 0
        return YouTubeLink(id!!, start)
    }

    private fun parseQuery(query: String): Map<String, String> =
        query.split('&').mapNotNull { pair ->
            val eq = pair.indexOf('=')
            if (eq <= 0) null else pair.substring(0, eq) to pair.substring(eq + 1)
        }.toMap()

    /**
     * Start-time values as YouTube writes them: `90`, `90s`, `1m30s`,
     * `1h2m3s`, or clock form `1:02:03` / `2:30`. Null when unparseable.
     */
    fun parseTimestamp(value: String?): Long? {
        val text = value?.trim()?.lowercase().orEmpty()
        if (text.isEmpty()) return null
        if (text.all { it.isDigit() }) return text.toLongOrNull()
        if (':' in text) {
            val parts = text.split(':')
            if (parts.size !in 2..3 || parts.any { it.isEmpty() || !it.all(Char::isDigit) }) return null
            val numbers = parts.map { it.toLongOrNull() ?: return null }
            return if (numbers.size == 2) numbers[0] * 60 + numbers[1]
            else numbers[0] * 3600 + numbers[1] * 60 + numbers[2]
        }
        val match = Regex("""^(?:(\d+)h)?(?:(\d+)m)?(?:(\d+)s?)?$""").matchEntire(text) ?: return null
        val (h, m, s) = match.destructured
        if (h.isEmpty() && m.isEmpty() && s.isEmpty()) return null
        return (h.toLongOrNull() ?: 0) * 3600 +
            (m.toLongOrNull() ?: 0) * 60 +
            (s.toLongOrNull() ?: 0)
    }

    /** `0:00`, `1:05`, `1:02:03` display form for a saved timestamp. */
    fun formatTimestamp(totalSeconds: Long): String {
        val seconds = totalSeconds.coerceAtLeast(0)
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        val ss = s.toString().padStart(2, '0')
        return if (h > 0) "$h:${m.toString().padStart(2, '0')}:$ss" else "$m:$ss"
    }

    fun thumbnailUrl(
        videoId: String,
        quality: YouTubeThumbnailQuality = YouTubeThumbnailQuality.HIGH,
    ): String? =
        if (isValidVideoId(videoId)) "https://i.ytimg.com/vi/$videoId/${quality.fileName}"
        else null

    fun watchUrl(videoId: String, startSeconds: Long = 0): String? {
        if (!isValidVideoId(videoId)) return null
        val base = "https://www.youtube.com/watch?v=$videoId"
        return if (startSeconds > 0) "$base&t=${startSeconds}s" else base
    }

    /**
     * Official YouTube embed player URL for a WebView/IFrame player.
     * Online playback in the official player only.
     */
    fun embedUrl(videoId: String, startSeconds: Long = 0, autoplay: Boolean = false): String? {
        if (!isValidVideoId(videoId)) return null
        val params = mutableListOf("rel=0", "playsinline=1")
        if (startSeconds > 0) params += "start=$startSeconds"
        if (autoplay) params += "autoplay=1"
        return "https://www.youtube.com/embed/$videoId?" + params.joinToString("&")
    }
}

// ---------------------------------------------------------------------------
// Shared pure-Kotlin helpers (URL candidates, tiny RSS reading, feed dates)
// ---------------------------------------------------------------------------

/** URLs embedded in shared/pasted text, trailing sentence punctuation cut. */
private fun urlCandidatesIn(text: String): List<String> =
    Regex("""(?i)https?://[^\s<>"']+""").findAll(text)
        .map { it.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}') }
        .toList()

private fun tagBlocks(xml: String, tag: String): List<String> =
    Regex("""(?is)<${Regex.escape(tag)}(?:\s[^>]*)?>(.*?)</${Regex.escape(tag)}\s*>""")
        .findAll(xml).map { it.groupValues[1] }.toList()

private fun tagText(xml: String, tag: String): String =
    tagBlocks(xml, tag).firstOrNull()?.let { cleanXmlText(it) } ?: ""

private fun attributeValue(xml: String, tag: String, attribute: String): String? {
    val tagMatch = Regex("""(?is)<${Regex.escape(tag)}\b([^>]*)>""").find(xml) ?: return null
    val attrMatch = Regex(
        """(?i)\b${Regex.escape(attribute)}\s*=\s*(?:"([^"]*)"|'([^']*)')"""
    ).find(tagMatch.groupValues[1]) ?: return null
    val value = attrMatch.groupValues[1].ifEmpty { attrMatch.groupValues[2] }
    return decodeXmlEntities(value).trim().takeIf { it.isNotBlank() }
}

/** Strip CDATA wrappers and any inner markup, decode entities, tidy space. */
private fun cleanXmlText(raw: String): String {
    var text = raw
    text = Regex("""(?is)<!\[CDATA\[(.*?)]]>""").replace(text) { it.groupValues[1] }
    text = Regex("""(?is)<[^>]+>""").replace(text, " ")
    return decodeXmlEntities(text).replace(Regex("""\s+"""), " ").trim()
}

private fun decodeXmlEntities(text: String): String {
    var out = Regex("""&#x([0-9a-fA-F]+);""").replace(text) { match ->
        match.groupValues[1].toIntOrNull(16)?.let { codePointToString(it) } ?: match.value
    }
    out = Regex("""&#(\d+);""").replace(out) { match ->
        match.groupValues[1].toIntOrNull()?.let { codePointToString(it) } ?: match.value
    }
    // &amp; last so "&amp;lt;" decodes to "&lt;", not "<".
    return out.replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&amp;", "&")
}

private fun codePointToString(codePoint: Int): String? = when {
    codePoint in 0..0xFFFF -> codePoint.toChar().toString()
    codePoint in 0x10000..0x10FFFF -> {
        val shifted = codePoint - 0x10000
        String(
            charArrayOf(
                (0xD800 + (shifted shr 10)).toChar(),
                (0xDC00 + (shifted and 0x3FF)).toChar(),
            )
        )
    }
    else -> null
}

private val monthNumbers = mapOf(
    "jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4, "may" to 5, "jun" to 6,
    "jul" to 7, "aug" to 8, "sep" to 9, "oct" to 10, "nov" to 11, "dec" to 12,
)

/**
 * Feed dates to epoch ms without platform date APIs: RFC 822
 * (`Mon, 01 Jan 2024 12:00:00 GMT`, numeric offsets, common zone names)
 * and ISO 8601 (`2024-01-01T12:00:00Z`, `+02:00`). Null when unparseable.
 */
private fun parseFeedDateEpochMs(raw: String): Long? {
    val text = raw.trim()
    if (text.isEmpty()) return null

    Regex(
        """(?i)(?:\w{3,9},\s*)?(\d{1,2})\s+([A-Za-z]{3,9})\s+(\d{4})\s+(\d{1,2}):(\d{2})(?::(\d{2}))?\s*([+-]\d{4}|[A-Za-z]{1,5})?"""
    ).matchEntire(text)?.let { match ->
        val month = monthNumbers[match.groupValues[2].take(3).lowercase()] ?: return null
        val offsetMinutes = zoneOffsetMinutes(match.groupValues[7]) ?: return null
        return epochMs(
            year = match.groupValues[3].toInt(),
            month = month,
            day = match.groupValues[1].toInt(),
            hour = match.groupValues[4].toInt(),
            minute = match.groupValues[5].toInt(),
            second = match.groupValues[6].toIntOrNull() ?: 0,
            offsetMinutes = offsetMinutes,
        )
    }

    Regex(
        """(\d{4})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2})(?::(\d{2}))?(?:\.\d+)?\s*(Z|[+-]\d{2}:?\d{2})?""",
        RegexOption.IGNORE_CASE,
    ).matchEntire(text)?.let { match ->
        val zone = match.groupValues[7].replace(":", "")
        val offsetMinutes = when {
            zone.isEmpty() || zone.equals("Z", ignoreCase = true) -> 0
            else -> zoneOffsetMinutes(zone) ?: return null
        }
        return epochMs(
            year = match.groupValues[1].toInt(),
            month = match.groupValues[2].toInt(),
            day = match.groupValues[3].toInt(),
            hour = match.groupValues[4].toInt(),
            minute = match.groupValues[5].toInt(),
            second = match.groupValues[6].toIntOrNull() ?: 0,
            offsetMinutes = offsetMinutes,
        )
    }
    return null
}

private fun zoneOffsetMinutes(zone: String): Int? {
    val text = zone.trim().uppercase()
    if (text.isEmpty()) return 0
    Regex("""^([+-])(\d{2})(\d{2})$""").matchEntire(text)?.let { match ->
        val minutes = match.groupValues[2].toInt() * 60 + match.groupValues[3].toInt()
        return if (match.groupValues[1] == "-") -minutes else minutes
    }
    return when (text) {
        "UT", "UTC", "GMT", "Z" -> 0
        "EST" -> -5 * 60; "EDT" -> -4 * 60
        "CST" -> -6 * 60; "CDT" -> -5 * 60
        "MST" -> -7 * 60; "MDT" -> -6 * 60
        "PST" -> -8 * 60; "PDT" -> -7 * 60
        else -> null
    }
}

private fun epochMs(
    year: Int, month: Int, day: Int,
    hour: Int, minute: Int, second: Int,
    offsetMinutes: Int,
): Long? {
    if (month !in 1..12 || day !in 1..31 || hour !in 0..23 ||
        minute !in 0..59 || second !in 0..60
    ) return null
    val days = daysFromCivil(year, month, day)
    val localSeconds = ((days * 24 + hour) * 60 + minute) * 60 + second
    return (localSeconds - offsetMinutes.toLong() * 60) * 1000
}

/** Days since 1970-01-01 for a civil date (Howard Hinnant's algorithm). */
private fun daysFromCivil(yearIn: Int, month: Int, day: Int): Long {
    val year = if (month <= 2) yearIn - 1 else yearIn
    val era = if (year >= 0) year / 400 else (year - 399) / 400
    val yearOfEra = year - era * 400
    val monthPrime = if (month > 2) month - 3 else month + 9
    val dayOfYear = (153 * monthPrime + 2) / 5 + day - 1
    val dayOfEra = yearOfEra * 365 + yearOfEra / 4 - yearOfEra / 100 + dayOfYear
    return era.toLong() * 146097 + dayOfEra - 719468
}
