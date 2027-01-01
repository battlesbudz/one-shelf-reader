package com.oneshelf.reader.core

import com.oneshelf.reader.core.sources.archiveDetailsUrl
import com.oneshelf.reader.core.sources.archiveReaderUrl
import com.oneshelf.reader.core.sources.borrowedBook
import com.oneshelf.reader.core.sources.isBorrowedLoan
import com.oneshelf.reader.core.sources.parseOpenLibrary
import com.oneshelf.reader.core.sources.sourceErrorMessage
import com.oneshelf.reader.voice.PausableSentenceQueue
import com.oneshelf.reader.voice.SentenceSpeaker
import com.oneshelf.reader.voice.VoicePlaybackState
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * Permanent regression tests for the owner's real-use reports
 * (2027-01-01, after installing 1.0): no sorting, read-aloud with no
 * reachable stop/pause, no swipe page turn, saved place resetting to
 * page one, and library search not finding imported books.
 */
class RealUseFixTest {

    private fun book(
        id: String, title: String, author: String,
        kind: BookKind = BookKind.EBOOK, addedAt: Long = 0,
        chapters: List<Chapter> = emptyList()
    ) = Book(id, title, author, kind, "/books/$id", chapters = chapters, addedAt = addedAt)

    // A realistic messy imported library: filename-ish titles, unknown
    // authors, "Surname, First" metadata, accents, series prefixes.
    private val library = listOf(
        book("b1", "The Clockwork Harbor", "Marina Vale", addedAt = 50),
        book("b2", "winter_orchard_final_v2", "Unknown author", addedAt = 40),
        book("b3", "Pride and Prejudice", "Austen, Jane", addedAt = 30),
        book("b4", "The Left Hand of Darkness", "Ursula K. Le Guin", addedAt = 20),
        book("b5", "A Wizard of Earthsea", "Ursula K. Le Guin",
            BookKind.AUDIOBOOK, addedAt = 10),
        book("b6", "Cien años de soledad", "Gabriel García Márquez", addedAt = 60),
        book("b7", "Harbor Lights", "Tomas Rey", BookKind.EXTERNAL, addedAt = 70),
    )

    // ---- A46 sorting ----

    @Test fun sortByTitleIgnoresLeadingArticles() {
        val titles = sortBooks(library, ShelfSort.TITLE).map { it.title }
        assertEquals(
            listOf(
                "Cien años de soledad", "The Clockwork Harbor",
                "Harbor Lights", "The Left Hand of Darkness",
                "Pride and Prejudice", "winter_orchard_final_v2",
                "A Wizard of Earthsea"
            ), titles)
    }

    @Test fun sortByAuthorUsesSurnameThenTitle() {
        val sorted = sortBooks(library, ShelfSort.AUTHOR)
        // Austen, Le Guin (x2, title order), García Márquez, Rey, Vale,
        // unknown author last.
        assertEquals(
            listOf("b3", "b4", "b5", "b6", "b7", "b1", "b2"),
            sorted.map { it.id })
        // Same author: title order (Left Hand before Wizard).
        assertTrue(sorted.indexOfFirst { it.id == "b4" } <
            sorted.indexOfFirst { it.id == "b5" })
    }

    @Test fun sortByRecentIsNewestFirst() {
        assertEquals(listOf("b7", "b6", "b1"),
            sortBooks(library, ShelfSort.RECENT).take(3).map { it.id })
    }

    @Test fun sortChoicePersistsInStore() {
        val f = File.createTempFile("shelf-sort", ".json"); f.delete()
        val store = LibraryStore(f)
        store.save(LibraryState(books = library, shelfSort = "author",
            lastOpenedBookId = "b4"))
        val loaded = LibraryStore(f).load()
        assertEquals("author", loaded.shelfSort)
        assertEquals(ShelfSort.AUTHOR, shelfSortFrom(loaded.shelfSort))
        assertEquals("b4", loaded.lastOpenedBookId)
        f.delete()
    }

    @Test fun oldLibraryFileWithoutSortStillLoads() {
        val f = File.createTempFile("shelf-old", ".json")
        f.writeText("""{"books":[],"progress":{},"bookmarks":[],"pairings":[],"reader":{},"player":{},"voice":"","external":[]}""")
        val loaded = LibraryStore(f).load()
        assertEquals(ShelfSort.RECENT, shelfSortFrom(loaded.shelfSort))
        f.delete()
    }

    // ---- A50 library search ----

    @Test fun searchByAuthorSurnameOnly() {
        val hits = searchLibrary(library, "austen")
        assertEquals(listOf("b3"), hits.map { it.book.id })
        assertEquals(listOf("b4", "b5"),
            searchLibrary(library, "guin").map { it.book.id }.sorted())
    }

    @Test fun searchTitleWordsOutOfOrder() {
        assertEquals("b1",
            searchLibrary(library, "harbor clockwork").first().book.id)
        assertEquals("b4",
            searchLibrary(library, "darkness left hand").first().book.id)
    }

    @Test fun searchPartialWordsAndMessyFilenameTitle() {
        assertEquals("b1", searchLibrary(library, "clock").first().book.id)
        assertEquals("b2", searchLibrary(library, "winter orchard").first().book.id)
        assertEquals("b2", searchLibrary(library, "orch").first().book.id)
    }

    @Test fun searchIgnoresAccentsAndCase() {
        assertEquals("b6", searchLibrary(library, "GARCIA MARQUEZ").first().book.id)
        assertEquals("b6", searchLibrary(library, "cien anos").first().book.id)
    }

    @Test fun searchTitlePlusAuthorTokens() {
        assertEquals("b3",
            searchLibrary(library, "pride austen").first().book.id)
        assertEquals("b5",
            searchLibrary(library, "wizard guin").first().book.id)
    }

    @Test fun searchRanksTitleMatchAboveTextMatchAndLabelsText() {
        val withText = library + book(
            "b8", "Salt and Cedar", "June Hartley", addedAt = 5,
            chapters = listOf(Chapter("One",
                "The clockwork harbor bell rang over the water.")))
        val hits = searchLibrary(withText, "clockwork harbor")
        assertEquals("b1", hits.first().book.id)
        val textHit = hits.first { it.book.id == "b8" }
        assertTrue(textHit.matchedInText)
        assertTrue(textHit.snippet.contains("clockwork", ignoreCase = true))
        assertFalse(hits.first().matchedInText)
    }

    @Test fun searchNoMatchIsEmptyNotEverything() {
        assertTrue(searchLibrary(library, "zzzzqqqq").isEmpty())
        assertEquals(library.size, searchLibrary(library, "  ").size)
    }

    // ---- A49 exact saved place ----

    @Test fun readerPositionRoundTripsExactPageInLongChapter() {
        val pages = 23
        val progress = readerProgress(
            chapterIndex = 2, pageIndex = 5, pageCount = pages,
            previous = Progress(audioPositionMs = 1234))
        assertEquals(2, progress.chapterIndex)
        assertEquals(6, progress.page)
        assertEquals(1234L, progress.audioPositionMs)
        assertEquals(5, readerPageIndex(progress, pages))
        // Fraction alone (older saves / audio sync) still lands close.
        assertEquals(5, readerPageIndex(Progress(2, 5.5 / pages), pages))
        assertEquals(0, readerPageIndex(Progress(0, 0.0), pages))
        assertEquals(pages - 1, readerPageIndex(Progress(0, 1.0), pages))
    }

    @Test fun progressSurvivesStoreReloadExactly() {
        val f = File.createTempFile("shelf-place", ".json"); f.delete()
        val place = readerProgress(2, 5, 23, Progress())
        LibraryStore(f).save(LibraryState(
            books = library, progress = mapOf("b1" to place)))
        val loaded = LibraryStore(f).load().progress["b1"]!!
        assertEquals(2, loaded.chapterIndex)
        assertEquals(5, readerPageIndex(loaded, 23))
        f.delete()
    }

    // ---- A47 read-aloud pause/resume/stop ----

    private class FakeSpeaker : SentenceSpeaker {
        val spoken = mutableListOf<String>()
        var stopCount = 0
        private var pendingDone: (() -> Unit)? = null
        override fun speak(text: String, onDone: () -> Unit,
                           onError: () -> Unit) {
            spoken += text; pendingDone = onDone
        }
        override fun stop() { stopCount++; pendingDone = null }
        fun finishSentence() { val d = pendingDone; pendingDone = null; d?.invoke() }
    }

    private fun sentences(n: Int) =
        (0 until n).map { Sentence(it, "Sentence $it.", it * 12, it * 12 + 11) }

    @Test fun voiceControlsStateIsImmediateAndPauseResumeStopWork() {
        val speaker = FakeSpeaker()
        val states = mutableListOf<VoicePlaybackState>()
        val heard = mutableListOf<Int>()
        val queue = PausableSentenceQueue(speaker)
        queue.start(sentences(4), 0,
            onSentence = { heard += it },
            onState = { states += it })
        // Speaking state exists immediately, before any engine callback.
        assertEquals(VoicePlaybackState.SPEAKING, queue.state)
        assertEquals(listOf("Sentence 0."), speaker.spoken)
        speaker.finishSentence()
        assertEquals(listOf("Sentence 0.", "Sentence 1."), speaker.spoken)

        queue.pause()
        assertEquals(VoicePlaybackState.PAUSED, queue.state)
        assertTrue(speaker.stopCount >= 1)

        queue.resume()
        assertEquals(VoicePlaybackState.SPEAKING, queue.state)
        // Resume re-speaks the paused sentence, never skips ahead.
        assertEquals("Sentence 1.", speaker.spoken.last())
        speaker.finishSentence()
        assertEquals("Sentence 2.", speaker.spoken.last())

        queue.stop()
        assertEquals(VoicePlaybackState.IDLE, queue.state)
        speaker.finishSentence() // late callback must not restart speech
        assertEquals("Sentence 2.", speaker.spoken.last())
        assertEquals(listOf(0, 1, 1, 2), heard)
        assertTrue(states.contains(VoicePlaybackState.PAUSED))
    }

    @Test fun voiceQueueFinishesToIdle() {
        val speaker = FakeSpeaker()
        val queue = PausableSentenceQueue(speaker)
        queue.start(sentences(2), 0, onSentence = {}, onState = {})
        speaker.finishSentence(); speaker.finishSentence()
        assertEquals(VoicePlaybackState.IDLE, queue.state)
    }

    @Test fun voiceEngineErrorPausesWithControlsReachable() {
        val failing = object : SentenceSpeaker {
            override fun speak(text: String, onDone: () -> Unit,
                               onError: () -> Unit) = onError()
            override fun stop() {}
        }
        val queue = PausableSentenceQueue(failing)
        queue.start(sentences(3), 0, onSentence = {}, onState = {})
        // Not idle, not racing: paused on the first sentence, stop works.
        assertEquals(VoicePlaybackState.PAUSED, queue.state)
        assertEquals(0, queue.currentIndex)
        queue.stop()
        assertEquals(VoicePlaybackState.IDLE, queue.state)
    }

    // ---- A54-A56 borrowed loans + public EPUB ----
    @Test fun borrowedEntryAcceptsOnlyArchiveLoanUrls() {
        val book = borrowedBook("Harry Potter and the Goblet of Fire",
            "J. K. Rowling",
            "https://archive.org/details/harrypottergoblet0000rowl",
            "https://covers.openlibrary.org/b/id/1-M.jpg", 42)!!
        assertEquals(BookKind.EXTERNAL, book.kind)
        assertEquals(ExternalService.ARCHIVE, book.externalService)
        assertTrue(isBorrowedLoan(book))
        assertEquals(book.id, borrowedBook("Same", "X",
            "https://archive.org/details/harrypottergoblet0000rowl",
            null, 99)!!.id) // stable id: re-adding dedupes
        assertNull(borrowedBook("X", "Y", "https://evil.example/details/x", null, 1))
        assertNull(borrowedBook("X", "Y", "http://archive.org/details/x", null, 1))
        assertNull(borrowedBook("X", "Y", "https://archive.org/download/x/x.epub", null, 1))
    }

    @Test fun archiveReaderUrlOpensBookReaderForLoan() {
        assertEquals("https://archive.org/details/abc123/page/n1/mode/1up",
            archiveReaderUrl("https://archive.org/details/abc123"))
        assertEquals("https://openlibrary.org/works/OL1W",
            archiveReaderUrl("https://openlibrary.org/works/OL1W"))
        assertEquals("https://archive.org/details/abc123",
            archiveDetailsUrl("https://archive.org/details/abc123/page/n1/mode/1up"))
    }

    @Test fun openLibraryBorrowableIsLoanAndPublicIsEpub() {
        val json = """{"docs":[
          {"title":"Harry Potter","author_name":["J. K. Rowling"],
           "ebook_access":"borrowable","lending_identifier_s":"hp0000rowl",
           "key":"/works/OL1W"},
          {"title":"Pride and Prejudice","author_name":["Jane Austen"],
           "ebook_access":"public","ia":["prideprejudice00aust"],
           "key":"/works/OL2W"}
        ]}"""
        val results = parseOpenLibrary(json)
        assertEquals(2, results.size)
        assertTrue(results[0].borrowOnly)
        assertEquals("https://archive.org/details/hp0000rowl",
            results[0].downloadUrl)
        assertFalse(results[1].borrowOnly)
        assertEquals("EPUB", results[1].format)
        assertEquals(
            "https://archive.org/download/prideprejudice00aust/prideprejudice00aust.epub",
            results[1].downloadUrl)
    }

    // ---- A51 free-source error mapping ----

    @Test fun sourceErrorsArePlainAndNamed() {
        assertTrue(sourceErrorMessage("Project Gutenberg", 401, null)
            .contains("401"))
        assertTrue(sourceErrorMessage("LibriVox", null,
            java.net.UnknownHostException("x")).contains("LibriVox"))
        assertTrue(sourceErrorMessage("Open Library", null,
            java.net.SocketTimeoutException("x")).contains("too long"))
        assertEquals("", sourceErrorMessage("Wikisource", 200, null))
    }
}
