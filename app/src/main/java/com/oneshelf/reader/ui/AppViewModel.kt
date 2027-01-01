package com.oneshelf.reader.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.oneshelf.reader.core.*
import com.oneshelf.reader.core.parse.Importer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

data class PairPrompt(val ebook: Book, val audiobook: Book)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val store = LibraryStore(File(app.filesDir, "library.json"))
    private val _state = MutableStateFlow(store.load())
    val state: StateFlow<LibraryState> = _state
    val message = MutableStateFlow<String?>(null)
    val pairPrompt = MutableStateFlow<PairPrompt?>(null)

    // One save at a time, in order, so an older state can never land
    // after a newer one.
    private val saveDispatcher = Dispatchers.IO.limitedParallelism(1)

    private fun update(transform: (LibraryState) -> LibraryState) {
        val next = transform(_state.value)
        _state.value = next
        viewModelScope.launch(saveDispatcher) { store.save(next) }
    }

    fun book(id: String): Book? =
        _state.value.books.firstOrNull { it.id == id }
            ?: _state.value.externalEntries.firstOrNull { it.id == id }

    fun pairedWith(book: Book): Book? {
        val s = _state.value
        val pairing = s.pairings.firstOrNull { it.ebookId == book.id || it.audiobookId == book.id }
            ?: return null
        val otherId = if (pairing.ebookId == book.id) pairing.audiobookId else pairing.ebookId
        return s.books.firstOrNull { it.id == otherId }
    }

    fun pairingFor(book: Book): Pairing? =
        _state.value.pairings.firstOrNull { it.ebookId == book.id || it.audiobookId == book.id }

    /** Import raw bytes (file picker / watched folder / download). */
    fun importBytes(filename: String, bytes: ByteArray, sourceUri: String) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { importBytesBlocking(filename, bytes, sourceUri) }
            message.value = result
        }
    }

    fun importBytesBlocking(filename: String, bytes: ByteArray, sourceUri: String): String {
        val app = getApplication<Application>()
        val parsed = Importer.import(filename, bytes, sourceUri)
        val parsedBook = parsed.book ?: return parsed.failureReason ?: "That file could not be read."
        // Stamp import time: Recent sort is newest-first, and the
        // parser leaves addedAt at 0.
        val book = if (parsedBook.addedAt == 0L)
            parsedBook.copy(addedAt = System.currentTimeMillis())
        else parsedBook
        // Copy the file into app storage so it works offline forever.
        val dir = File(app.filesDir, "books").apply { mkdirs() }
        val ext = filename.substringAfterLast('.', "bin").lowercase()
        var stored: Book
        if (parsed.chapterFiles.isNotEmpty()) {
            // Zip of chapter audio: extract chapters into the book's own
            // folder (writer refuses any path outside it) and point each
            // chapter at its file.
            val bookDir = File(dir, book.id)
            val written = com.oneshelf.reader.core.parse.writeChapterFiles(
                bookDir, parsed.chapterFiles)
            val byName = written.associateBy { it.name }
            stored = book.copy(
                sourceUri = bookDir.absolutePath,
                chapters = book.chapters.map { chapter ->
                    chapter.copy(
                        audioFile = byName[chapter.audioFile]?.absolutePath ?: chapter.audioFile)
                }
            )
        } else {
            val dest = File(dir, "${book.id}.$ext")
            dest.writeBytes(bytes)
            stored = book.copy(sourceUri = dest.absolutePath)
        }
        // Cover art for EPUBs.
        if (ext == "epub") {
            val cover = runCatching {
                com.oneshelf.reader.core.parse.EpubParser.parse(bytes).cover
            }.getOrNull()
            if (cover != null) {
                val coverFile = File(File(app.filesDir, "covers").apply { mkdirs() }, "${book.id}.img")
                coverFile.writeBytes(cover)
                stored = stored.copy(coverPath = coverFile.absolutePath)
            }
        }
        val s = _state.value
        if (s.books.any { dedupeKey(it) == dedupeKey(stored) }) {
            return "\"${stored.title}\" is already on your shelf."
        }
        update { it.copy(books = it.books + stored) }
        checkPairing(stored)
        return "Added \"${stored.title}\" to your shelf."
    }

    private fun checkPairing(newBook: Book) {
        val s = _state.value
        val others = s.books.filter { it.id != newBook.id }
        val candidates = when (newBook.kind) {
            BookKind.EBOOK -> others.filter { it.kind == BookKind.AUDIOBOOK }
                .map { it to matchScore(newBook, it) }
            BookKind.AUDIOBOOK -> others.filter { it.kind == BookKind.EBOOK }
                .map { it to matchScore(it, newBook) }
            BookKind.EXTERNAL -> emptyList()
        }
        val strong = candidates.firstOrNull { it.second == MatchStrength.STRONG }
        if (strong != null) {
            val (ebook, audio) = if (newBook.kind == BookKind.EBOOK) newBook to strong.first
            else strong.first to newBook
            update { pair(it, ebook.id, audio.id) }
            message.value = "Paired \"${newBook.title}\" — reading and listening now share one place."
            return
        }
        val weak = candidates.firstOrNull { it.second == MatchStrength.WEAK }
        if (weak != null) {
            val (ebook, audio) = if (newBook.kind == BookKind.EBOOK) newBook to weak.first
            else weak.first to newBook
            pairPrompt.value = PairPrompt(ebook, audio)
        }
    }

    fun confirmPair(prompt: PairPrompt) {
        update { pair(it, prompt.ebook.id, prompt.audiobook.id) }
        pairPrompt.value = null
    }

    fun dismissPairPrompt() { pairPrompt.value = null }

    fun manualPair(ebookId: String, audiobookId: String) =
        update { pair(it, ebookId, audiobookId) }

    fun unpair(book: Book) {
        val p = pairingFor(book) ?: return
        update { unpair(it, p.ebookId, p.audiobookId) }
    }

    fun setProgress(bookId: String, progress: Progress) {
        val next = _state.value.copy(
            progress = _state.value.progress +
                (bookId to progress.copy(updatedAt = System.currentTimeMillis())))
        _state.value = next
        // Small immediate progress write, never queued behind
        // whole-library saves.
        viewModelScope.launch(saveDispatcher) { store.saveProgress(next.progress) }
    }

    /** Blocking progress flush for backgrounding (ON_STOP). */
    fun flushProgress() {
        runCatching { store.saveProgress(_state.value.progress) }
    }

    fun setShelfSort(sort: ShelfSort) =
        update { it.copy(shelfSort = sort.name.lowercase()) }

    fun setLastOpened(bookId: String) {
        if (_state.value.lastOpenedBookId != bookId)
            update { it.copy(lastOpenedBookId = bookId) }
    }

    fun addBookmark(book: Book, label: String) {
        val p = _state.value.progress[book.id] ?: Progress()
        update { it.copy(bookmarks = it.bookmarks + Bookmark(book.id, label, p)) }
        message.value = "Bookmark saved."
    }

    fun removeBookmark(bookmark: Bookmark) =
        update { it.copy(bookmarks = it.bookmarks - bookmark) }

    fun setReaderSettings(settings: ReaderSettings) =
        update { it.copy(readerSettings = settings) }

    fun setPlayerSettings(bookId: String, settings: PlayerSettings) =
        update { it.copy(playerSettings = it.playerSettings + (bookId to settings)) }

    fun setVoiceChoice(choice: String) = update { it.copy(voiceChoice = choice) }

    fun addExternal(title: String, author: String, service: ExternalService, fraction: Float) {
        val book = Book(
            id = "ext-" + UUID.randomUUID().toString().take(8),
            title = title.ifBlank { "Untitled" }, author = author,
            kind = BookKind.EXTERNAL, sourceUri = service.packageName,
            externalService = service, addedAt = System.currentTimeMillis()
        )
        update {
            it.copy(
                externalEntries = it.externalEntries + book,
                progress = it.progress + (book.id to Progress(fractionInChapter = fraction.toDouble()))
            )
        }
        message.value = "Added \"${book.title}\" (${service.displayName})."
    }

    /** Add a borrow-only loan to the shelf (A55). Online reading
     *  only; nothing is downloaded or converted. */
    fun addBorrowed(title: String, author: String, loanUrl: String,
                    coverUrl: String?) {
        val book = com.oneshelf.reader.core.sources.borrowedBook(
            title, author, loanUrl, coverUrl, System.currentTimeMillis())
        if (book == null) {
            message.value = "That borrow link was not recognized."
            return
        }
        if (_state.value.externalEntries.any { it.id == book.id }) {
            message.value = "\"${book.title}\" is already on your shelf."
            return
        }
        update { it.copy(externalEntries = it.externalEntries + book) }
        message.value = "Added \"${book.title}\" to your shelf. " +
            "Open it to borrow and read online inside One Shelf."
    }

    fun setExternalProgress(bookId: String, fraction: Float) =
        setProgress(bookId, Progress(fractionInChapter = fraction.toDouble()))

    fun removeBook(book: Book) = update {
        it.copy(
            books = it.books - book,
            externalEntries = it.externalEntries - book,
            pairings = it.pairings.filterNot { p -> p.ebookId == book.id || p.audiobookId == book.id },
            bookmarks = it.bookmarks.filterNot { b -> b.bookId == book.id }
        )
    }

    /** Flip listening -> reading: returns text progress for the ebook. */
    fun syncAudioToText(audio: Book, positionMs: Long): Progress? {
        val ebook = pairedWith(audio)?.takeIf { it.kind == BookKind.EBOOK } ?: return null
        val pairing = pairingFor(audio)
        val result = audioToText(audio.chapters, ebook.chapters, positionMs, pairing?.syncOffsetFraction ?: 0.0)
        val progress = Progress(result.chapterIndex, result.fractionInChapter, positionMs)
        setProgress(ebook.id, progress)
        setProgress(audio.id, Progress(result.chapterIndex, result.fractionInChapter, positionMs))
        return progress
    }

    /** Flip reading -> listening: returns audio position ms. */
    fun syncTextToAudio(ebook: Book): Long? {
        val audio = pairedWith(ebook)?.takeIf { it.kind == BookKind.AUDIOBOOK } ?: return null
        val pairing = pairingFor(ebook)
        val p = _state.value.progress[ebook.id] ?: Progress()
        val ms = textToAudio(audio.chapters, ebook.chapters, p.chapterIndex, p.fractionInChapter,
            pairing?.syncOffsetFraction ?: 0.0)
        setProgress(audio.id, p.copy(audioPositionMs = ms))
        return ms
    }

    fun pinSyncHere(audio: Book, positionMs: Long) {
        val ebook = pairedWith(audio) ?: return
        val p = _state.value.progress[ebook.id] ?: Progress()
        val offset = syncHere(audio.chapters, ebook.chapters, positionMs, p.chapterIndex, p.fractionInChapter)
        update { s ->
            s.copy(pairings = s.pairings.map {
                if (it.audiobookId == audio.id) it.copy(
                    syncOffsetFraction = offset,
                    pinnedAnchors = it.pinnedAnchors + PinnedAnchor(positionMs, p.chapterIndex, p.fractionInChapter)
                ) else it
            })
        }
        message.value = "Sync pinned here. This book will line up closer from now on."
    }
}
