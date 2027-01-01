package com.oneshelf.reader.core.follows

import com.oneshelf.reader.core.BookKind
import org.junit.Assert.*
import org.junit.Test

class FollowsTest {

    // -- Royal Road URL handling -------------------------------------------

    @Test fun royalRoadStoryUrlVariantsGiveFictionId() {
        assertEquals("12345", RoyalRoad.fictionIdFromUrl("https://www.royalroad.com/fiction/12345"))
        assertEquals("12345", RoyalRoad.fictionIdFromUrl("https://www.royalroad.com/fiction/12345/the-clockwork-harbor"))
        assertEquals("12345", RoyalRoad.fictionIdFromUrl("http://royalroad.com/fiction/12345/the-clockwork-harbor/"))
        assertEquals("12345", RoyalRoad.fictionIdFromUrl("https://www.royalroad.com/fiction/12345/the-clockwork-harbor/chapter/67890/chapter-one"))
        assertEquals("12345", RoyalRoad.fictionIdFromUrl("https://www.royalroad.com/fiction/syndication/12345"))
        assertEquals("12345", RoyalRoad.fictionIdFromUrl("  https://www.royalroad.com/fiction/12345/story?utm_source=share#top  "))
        assertEquals(
            "12345",
            RoyalRoad.fictionIdFromUrl("Read this: https://www.royalroad.com/fiction/12345/the-clockwork-harbor — it is great"),
        )
    }

    @Test fun royalRoadRejectsOtherHostsAndNonStoryLinks() {
        assertNull(RoyalRoad.fictionIdFromUrl("https://www.royalroad.com/profile/12345"))
        assertNull(RoyalRoad.fictionIdFromUrl("https://www.royalroad.com/fiction/not-a-number/story"))
        assertNull(RoyalRoad.fictionIdFromUrl("https://www.royalroad.com.evil.example/fiction/12345/story"))
        assertNull(RoyalRoad.fictionIdFromUrl("https://notroyalroad.com/fiction/12345/story"))
        assertNull(RoyalRoad.fictionIdFromUrl("https://example.com/fiction/12345/story"))
        assertNull(RoyalRoad.fictionIdFromUrl(""))
        assertNull(RoyalRoad.fictionIdFromUrl(null))
        assertNull(RoyalRoad.fictionIdFromUrl("no link in this text"))
    }

    @Test fun royalRoadSyndicationAndStoryUrls() {
        assertEquals(
            "https://www.royalroad.com/fiction/syndication/12345",
            RoyalRoad.syndicationUrl("12345"),
        )
        assertEquals("https://www.royalroad.com/fiction/12345", RoyalRoad.storyUrl("12345"))
        assertNull(RoyalRoad.syndicationUrl("12a45"))
        assertNull(RoyalRoad.syndicationUrl(""))
        assertNull(RoyalRoad.storyUrl("0"))
        assertTrue(RoyalRoad.isValidFictionId("987654"))
        assertFalse(RoyalRoad.isValidFictionId("-1"))
    }

    // -- Royal Road RSS parsing ---------------------------------------------

    private val rssFixture = """
        <?xml version="1.0" encoding="UTF-8"?>
        <rss version="2.0" xmlns:dc="http://purl.org/dc/elements/1.1/">
          <channel>
            <title><![CDATA[The Clockwork Harbor]]></title>
            <link>https://www.royalroad.com/fiction/12345/the-clockwork-harbor</link>
            <description>A harbor &amp; its tide bell.</description>
            <dc:creator>Marina Vale</dc:creator>
            <image>
              <url>https://cdn.example/covers/clockwork-harbor.jpg</url>
              <title>The Clockwork Harbor</title>
              <link>https://www.royalroad.com/fiction/12345</link>
            </image>
            <item>
              <title>Chapter Two: The Second Bell</title>
              <link>https://www.royalroad.com/fiction/12345/the-clockwork-harbor/chapter/200/chapter-two</link>
              <guid isPermaLink="false">chapter-200</guid>
              <pubDate>Tue, 02 Jan 2024 12:00:00 +0200</pubDate>
              <description>SECRET CHAPTER BODY that must never be stored.</description>
            </item>
            <item>
              <title>Chapter One: The Tide Bell &amp; the Keeper&#39;s Key</title>
              <link>https://www.royalroad.com/fiction/12345/the-clockwork-harbor/chapter/100/chapter-one</link>
              <guid isPermaLink="false">chapter-100</guid>
              <pubDate>Mon, 01 Jan 2024 12:00:00 GMT</pubDate>
              <description>SECRET CHAPTER BODY that must never be stored.</description>
            </item>
          </channel>
        </rss>
    """.trimIndent()

    @Test fun rssParsesStoryAndChapterMetadataOnly() {
        val feed = RoyalRoad.parseRss(rssFixture)!!
        assertEquals("12345", feed.fictionId)
        assertEquals("The Clockwork Harbor", feed.title)
        assertEquals("Marina Vale", feed.author)
        assertEquals("A harbor & its tide bell.", feed.description)
        assertEquals("https://cdn.example/covers/clockwork-harbor.jpg", feed.coverUrl)
        assertEquals(2, feed.chapters.size)
        // Feed order preserved (newest first).
        assertEquals("chapter-200", feed.chapters[0].guid)
        assertEquals("Chapter Two: The Second Bell", feed.chapters[0].title)
        assertTrue(feed.chapters[0].link.endsWith("/chapter/200/chapter-two"))
        assertEquals(1704189600000L, feed.chapters[0].pubDateEpochMs) // 10:00 UTC
        assertEquals("Chapter One: The Tide Bell & the Keeper's Key", feed.chapters[1].title)
        assertEquals(1704110400000L, feed.chapters[1].pubDateEpochMs) // 12:00 UTC
        // Chapter bodies are never read into the model.
        assertFalse(feed.toString().contains("SECRET CHAPTER BODY"))
    }

    @Test fun rssAuthorFallbacksAndGuidFallback() {
        val xml = """
            <rss version="2.0"><channel>
              <title>Fallback Story</title>
              <link>https://www.royalroad.com/fiction/777/fallback</link>
              <managingEditor>editor@example.com (Tom Rey)</managingEditor>
              <item>
                <title>Only Chapter</title>
                <link>https://www.royalroad.com/fiction/777/fallback/chapter/1/only</link>
                <pubDate>2024-01-03T09:30:00Z</pubDate>
              </item>
            </channel></rss>
        """.trimIndent()
        val feed = RoyalRoad.parseRss(xml)!!
        assertEquals("Tom Rey", feed.author)
        assertEquals("777", feed.fictionId)
        assertEquals(1, feed.chapters.size)
        // No guid element: the chapter link is the stable identity.
        assertEquals(feed.chapters[0].link, feed.chapters[0].guid)
        assertEquals(1704274200000L, feed.chapters[0].pubDateEpochMs)
        assertNull(feed.coverUrl)
    }

    @Test fun rssRejectsNonFeedTextAndHandlesEmptyFeed() {
        assertNull(RoyalRoad.parseRss(null))
        assertNull(RoyalRoad.parseRss(""))
        assertNull(RoyalRoad.parseRss("<html><body>not a feed</body></html>"))
        val empty = RoyalRoad.parseRss(
            "<rss version=\"2.0\"><channel><title>Quiet Story</title></channel></rss>"
        )!!
        assertEquals("Quiet Story", empty.title)
        assertTrue(empty.chapters.isEmpty())
    }

    // -- New-chapter detection, read state, saved place ----------------------

    private fun chapter(guid: String, day: Int) = RoyalRoadChapter(
        title = "Chapter $guid",
        link = "https://www.royalroad.com/fiction/12345/story/chapter/$guid/x",
        guid = guid,
        pubDateEpochMs = day * 86_400_000L,
    )

    @Test fun firstFollowBadgesNothingThenMergeFindsNewChapters() {
        val firstFeed = RoyalRoadFeed(
            fictionId = "12345", title = "Story", author = "Author",
            chapters = listOf(chapter("2", 2), chapter("1", 1)),
        )
        val followed = FollowedStory.fromFeed("12345", firstFeed, addedAtEpochMs = 100)
        assertEquals(0, followed.newChapterCount)
        assertFalse(followed.hasNewChapters)
        assertEquals(2, followed.unreadCount)

        val nextFeed = firstFeed.copy(
            chapters = listOf(chapter("3", 3), chapter("2", 2), chapter("1", 1)),
        )
        assertEquals(
            listOf("3"),
            RoyalRoad.detectNewChapters(followed.chapters, nextFeed).map { it.guid },
        )
        val merged = followed.mergeFeed(nextFeed, checkedAtEpochMs = 200)
        assertTrue(merged.hasNewChapters)
        assertEquals(listOf("3"), merged.newChapters.map { it.guid })
        assertEquals(1, merged.story.newChapterCount)
        assertEquals(3, merged.story.unreadCount)
        assertEquals(200L, merged.story.lastCheckedAtEpochMs)

        // Re-checking the same feed finds nothing new and keeps the badge.
        val rechecked = merged.story.mergeFeed(nextFeed, checkedAtEpochMs = 300)
        assertFalse(rechecked.hasNewChapters)
        assertEquals(1, rechecked.story.newChapterCount)

        // An empty/garbled fetch keeps known chapters instead of wiping them.
        val garbled = merged.story.mergeFeed(RoyalRoadFeed(), checkedAtEpochMs = 400)
        assertEquals(3, garbled.story.chapters.size)
        assertFalse(garbled.hasNewChapters)
    }

    @Test fun readUnreadSavedPlaceAndResume() {
        val feed = RoyalRoadFeed(
            title = "Story",
            chapters = listOf(chapter("3", 3), chapter("2", 2), chapter("1", 1)),
        )
        var story = FollowedStory.fromFeed("12345", feed)
        // Reading order is oldest first even though the feed is newest first.
        assertEquals(listOf("1", "2", "3"), story.chaptersInReadingOrder().map { it.guid })
        assertEquals("1", story.resumeChapter()?.guid)
        assertEquals("1", story.nextUnreadChapter()?.guid)

        story = story.openChapter("1")
        assertTrue(story.isRead("1"))
        assertEquals("1", story.savedPlaceGuid)
        assertEquals("1", story.resumeChapter()?.guid) // saved place wins
        assertEquals("2", story.nextUnreadChapter()?.guid)

        story = story.markRead("2")
        assertEquals("1", story.savedPlaceGuid) // marking read does not move place
        story = story.savePlace("3")
        assertEquals("3", story.resumeChapter()?.guid)
        assertFalse(story.isRead("3"))

        story = story.markUnread("1")
        assertFalse(story.isRead("1"))
        assertEquals(2, story.unreadCount)

        // Unknown guids are no-ops, never corrupt state.
        assertEquals(story, story.openChapter("missing"))
        assertEquals(story, story.savePlace("missing"))

        val caughtUp = story.markAllRead()
        assertEquals(0, caughtUp.unreadCount)
        assertEquals(0, caughtUp.newChapterCount)
        assertNull(caughtUp.nextUnreadChapter())
    }

    @Test fun followedStoryShelfBookIsMetadataOnly() {
        val feed = RoyalRoad.parseRss(rssFixture)!!
        val book = FollowedStory.fromFeed("12345", feed, addedAtEpochMs = 42).toBook()
        assertEquals("royalroad:12345", book.id)
        assertEquals(BookKind.EXTERNAL, book.kind)
        assertEquals("The Clockwork Harbor", book.title)
        assertEquals("Marina Vale", book.author)
        assertEquals("https://www.royalroad.com/fiction/12345", book.sourceUri)
        assertEquals(2, book.chapters.size)
        assertEquals("Chapter One: The Tide Bell & the Keeper's Key", book.chapters[0].title)
        assertTrue(book.chapters.all { it.text.isEmpty() })
    }

    // -- YouTube URL/id parsing ----------------------------------------------

    private val videoId = "abcDEF123_-" // 11 chars

    @Test fun youtubeUrlVariantsGiveVideoId() {
        val urls = listOf(
            "https://www.youtube.com/watch?v=$videoId",
            "https://www.youtube.com/watch?v=$videoId&list=PL123&index=4",
            "https://youtube.com/watch?v=$videoId",
            "https://m.youtube.com/watch?v=$videoId",
            "https://music.youtube.com/watch?v=$videoId",
            "https://youtu.be/$videoId",
            "https://youtu.be/$videoId?si=share-token",
            "https://www.youtube.com/shorts/$videoId",
            "https://www.youtube.com/live/$videoId?feature=share",
            "https://www.youtube.com/embed/$videoId",
            "https://www.youtube-nocookie.com/embed/$videoId",
            "https://www.youtube.com/v/$videoId",
            videoId,
            "Watch this https://youtu.be/$videoId tonight",
        )
        for (url in urls) assertEquals(url, videoId, YouTube.videoIdFromUrl(url))
    }

    @Test fun youtubeRejectsNonVideoAndLookalikeLinks() {
        assertNull(YouTube.videoIdFromUrl("https://www.youtube.com/playlist?list=PL123"))
        assertNull(YouTube.videoIdFromUrl("https://www.youtube.com/@somechannel"))
        assertNull(YouTube.videoIdFromUrl("https://www.youtube.com/results?search_query=harbor"))
        assertNull(YouTube.videoIdFromUrl("https://www.youtube.com/watch?v=tooShort"))
        assertNull(YouTube.videoIdFromUrl("https://youtu.be/waytoolongvideoid"))
        assertNull(YouTube.videoIdFromUrl("https://youtube.com.evil.example/watch?v=$videoId"))
        assertNull(YouTube.videoIdFromUrl("https://notyoutube.com/watch?v=$videoId"))
        assertNull(YouTube.videoIdFromUrl("https://vimeo.com/123456789"))
        assertNull(YouTube.videoIdFromUrl(""))
        assertNull(YouTube.videoIdFromUrl(null))
        assertFalse(YouTube.isValidVideoId("abcDEF123_")) // 10 chars
        assertFalse(YouTube.isValidVideoId("abcDEF123_!")) // bad character
    }

    @Test fun youtubeStartTimesAreParsedFromLinks() {
        assertEquals(90L, YouTube.parseLink("https://youtu.be/$videoId?t=90")?.startSeconds)
        assertEquals(90L, YouTube.parseLink("https://www.youtube.com/watch?v=$videoId&t=1m30s")?.startSeconds)
        assertEquals(3723L, YouTube.parseLink("https://www.youtube.com/watch?v=$videoId&t=1h2m3s")?.startSeconds)
        assertEquals(45L, YouTube.parseLink("https://www.youtube.com/embed/$videoId?start=45")?.startSeconds)
        assertEquals(0L, YouTube.parseLink("https://youtu.be/$videoId")?.startSeconds)
        assertEquals(90L, YouTube.parseTimestamp("1:30"))
        assertEquals(3723L, YouTube.parseTimestamp("1:02:03"))
        assertNull(YouTube.parseTimestamp("soon"))
        assertNull(YouTube.parseTimestamp(""))
    }

    @Test fun youtubeThumbnailWatchAndEmbedUrls() {
        assertEquals(
            "https://i.ytimg.com/vi/$videoId/hqdefault.jpg",
            YouTube.thumbnailUrl(videoId),
        )
        assertEquals(
            "https://i.ytimg.com/vi/$videoId/maxresdefault.jpg",
            YouTube.thumbnailUrl(videoId, YouTubeThumbnailQuality.MAX_RES),
        )
        assertEquals("https://www.youtube.com/watch?v=$videoId", YouTube.watchUrl(videoId))
        assertEquals(
            "https://www.youtube.com/watch?v=$videoId&t=90s",
            YouTube.watchUrl(videoId, 90),
        )
        assertEquals(
            "https://www.youtube.com/embed/$videoId?rel=0&playsinline=1&start=90",
            YouTube.embedUrl(videoId, 90),
        )
        assertEquals(
            "https://www.youtube.com/embed/$videoId?rel=0&playsinline=1&autoplay=1",
            YouTube.embedUrl(videoId, autoplay = true),
        )
        assertNull(YouTube.thumbnailUrl("bad"))
        assertNull(YouTube.watchUrl("bad"))
        assertNull(YouTube.embedUrl("bad"))
    }

    // -- YouTube timestamp save/restore ----------------------------------------

    @Test fun youtubeTimestampRoundTripsThroughEncodeDecode() {
        val place = YouTubeSavedPlace.of(videoId, 754, durationSeconds = 3600, updatedAtEpochMs = 123456)!!
        assertEquals(754L, place.resumeSeconds)
        assertFalse(place.isFinished)
        assertEquals(place, YouTubeSavedPlace.decode(place.encode()))

        val noDuration = YouTubeSavedPlace.of(videoId, 30)!!
        assertEquals(noDuration, YouTubeSavedPlace.decode(noDuration.encode()))
        assertNull(YouTubeSavedPlace.decode("not-a-place"))
        assertNull(YouTubeSavedPlace.decode("$videoId|abc||0"))
        assertNull(YouTubeSavedPlace.decode(null))
        assertNull(YouTubeSavedPlace.of("bad-id", 10))
    }

    @Test fun youtubeTimestampClampsAndFinishedResumesFromStart() {
        assertEquals(0L, YouTubeSavedPlace.of(videoId, -5)!!.positionSeconds)
        assertEquals(3600L, YouTubeSavedPlace.of(videoId, 9999, durationSeconds = 3600)!!.positionSeconds)

        val finished = YouTubeSavedPlace.of(videoId, 3595, durationSeconds = 3600)!!
        assertTrue(finished.isFinished)
        assertEquals(0L, finished.resumeSeconds)

        val midVideo = YouTubeSavedPlace.of(videoId, 1800, durationSeconds = 3600)!!
        assertFalse(midVideo.isFinished)
        assertEquals(1800L, midVideo.resumeSeconds)
    }

    @Test fun youtubeEntrySavesAndRestoresTimestamp() {
        var entry = YouTubeEntry.fromLink("https://youtu.be/$videoId?t=1m30s", title = "Harbor Tour")!!
        assertEquals(videoId, entry.videoId)
        assertEquals(90L, entry.resumeSeconds)
        assertEquals("https://i.ytimg.com/vi/$videoId/hqdefault.jpg", entry.thumbnailUrl)
        assertTrue(entry.embedUrl().contains("start=90"))

        entry = entry.withTimestamp(754, durationSeconds = 3600, updatedAtEpochMs = 999)
        assertEquals(754L, entry.resumeSeconds)
        assertEquals("12:34", YouTube.formatTimestamp(entry.resumeSeconds))
        // Persisted form restores the same place on a fresh entry.
        val restored = YouTubeEntry(videoId, savedPlace = YouTubeSavedPlace.decode(entry.savedPlace!!.encode()))
        assertEquals(754L, restored.resumeSeconds)

        assertEquals(0L, entry.clearTimestamp().resumeSeconds)
        assertNull(YouTubeEntry.fromLink("https://example.com/watch?v=$videoId"))

        val book = entry.toBook()
        assertEquals("youtube:$videoId", book.id)
        assertEquals(BookKind.EXTERNAL, book.kind)
        assertEquals(3_600_000L, book.durationMs)
    }

    @Test fun youtubeFormatTimestamp() {
        assertEquals("0:00", YouTube.formatTimestamp(0))
        assertEquals("1:05", YouTube.formatTimestamp(65))
        assertEquals("12:34", YouTube.formatTimestamp(754))
        assertEquals("1:02:03", YouTube.formatTimestamp(3723))
        assertEquals("0:00", YouTube.formatTimestamp(-10))
    }
}
